package app.shkriuss.feature.shelf

import android.graphics.Color
import android.net.Uri
import androidx.room3.withWriteTransaction
import androidx.sqlite.execSQL
import app.shkriuss.core.backup.BackupAnswer
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupStep
import app.shkriuss.core.backup.BackupSummary
import app.shkriuss.core.backup.CheckedBackup
import app.shkriuss.core.backup.CheckedFile
import app.shkriuss.core.backup.NotWipedException
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordDao
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.testing.BeforeATransaction
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.TestIdSource.Companion.idNumber
import app.shkriuss.core.testing.jpeg
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.rename
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.shelf.data.ItemEntity
import app.shkriuss.feature.shelf.data.PhotoEntity
import app.shkriuss.feature.shelf.data.PlaceEntity
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.time.LocalDateTime
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
import org.robolectric.annotation.GraphicsMode

/**
 * Shelf's records and photos in a backup and out of one
 * (docs/apps/shelf/spec.md, "Backup contents"): the bytes of each record, a
 * backup that comes back on another phone byte for byte, what is left out,
 * everything that a restore refuses, and which streams move in after it.
 * Most backups here go through `Backups` of `core/backup`, with real keys,
 * to a document of a test's file picker.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShelfBackupContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val phones = mutableListOf<ShelfPhone>()
    private val document = TestDocuments.uri(DOCUMENT_NAME)

    @Before
    fun aFilePicker() = pickerDocumentsIn(temporary.newFolder())

    @After
    fun closeThePhones() = phones.forEach { it.close() }

    private fun phone(): ShelfPhone = ShelfPhone(temporary.newFolder()).also { phones += it }

    /** Two phones with the same recovery key. */
    private fun twoPhones(): Pair<ShelfPhone, ShelfPhone> {
        val first = phone()
        val second = phone()
        second.giveKeys(first.giveKeys())
        return first to second
    }

    private fun backUp(phone: ShelfPhone): BackupStep = runBlocking { phone.services.backups.write(document) {} }

    /** Restores the document on [phone] as Settings does: the check and its question first. */
    private fun restore(phone: ShelfPhone): BackupStep = runBlocking {
        when (val question = phone.services.backups.look(document) {}) {
            is BackupStep.Question -> phone.services.backups.restore(document, question) {}
            else -> question
        }
    }

    // The bytes of each record.

    @Test
    fun theBytesOfEachRecordAreThoseOfTheExampleInTheSpecification() {
        val place = PlaceEntity(fieldsOf(ROOM), 0, "Storage room")
        val item = ItemEntity(fieldsOf(CHAIR), 0, "Folding chair", ROOM, spot = "Box 3, top shelf", pieces = 2, note = "Lent to Nino", photoChanges = 1)
        val photo = PhotoEntity(fieldsOf(PHOTO), 0, CHAIR, position = 0, size = 512_000, wrappedKey = KEY)

        assertBytes(place, "place", "000c 53746f7261676520726f6f6d")
        assertBytes(
            item,
            "item",
            "6f1c2b3a4d5e4f608a7b9c0d1e2f3a4b 0002 00000001 000d 466f6c64696e67206368616972 " +
                "0010 426f7820332c20746f70207368656c66 000c 4c656e7420746f204e696e6f",
        )
        assertBytes(photo, "photo", "7c9e6679742540de944be07fc1f90ae7 00 0007d000 00ad ${KEY.toHex()}")
        assertTrue(KEY.toHex().startsWith("53484b010401"))
        assertBytes(item.copy(placeId = NO_PLACE, spot = "", note = ""), "item", "$NO_ID 0002 00000001 000d 466f6c64696e67206368616972 0000 0000")
    }

    @Test
    fun theBytesOfTheWipedFormsAreThoseOfTheSpecification() {
        assertBytes(ShelfRules.wiped(PlaceEntity(fieldsOf(ROOM, deleted = true), 0, "Storage room")), "place", "0000")
        assertBytes(
            ShelfRules.wiped(ItemEntity(fieldsOf(CHAIR, deleted = true), 0, "Folding chair", ROOM, "Box 3", 2, "Lent to Nino", 1)),
            "item",
            "$NO_ID 0000 00000000 0000 0000 0000",
        )
        assertBytes(
            ShelfRules.wiped(PhotoEntity(fieldsOf(PHOTO, deleted = true), 0, CHAIR, position = 2, size = 512_000, wrappedKey = KEY)),
            "photo",
            "7c9e6679742540de944be07fc1f90ae7 00 00000000 0000",
        )
    }

    /** The longest names, spots and notes in bytes, the largest numbers, and signs outside the 16-bit ones. */
    @Test
    fun theLimitsThemselvesAreTaken() {
        fun signs(count: Int) = "\uD83D\uDE00".repeat(count)
        val place = PlaceEntity(fieldsOf(ROOM), 0, signs(60))
        val item = ItemEntity(fieldsOf(CHAIR), 0, signs(100), ROOM, signs(100), pieces = 9_999, note = signs(1_000), photoChanges = Int.MAX_VALUE)
        val photo = PhotoEntity(fieldsOf(PHOTO), 0, CHAIR, position = 3, size = 10_000_000, wrappedKey = KEY + ByteArray(1_024 - KEY.size))

        assertEquals(2 + 240, ShelfBackupCodec.encode(place).content.size)
        assertEquals(28 + 400 + 400 + 4_000, ShelfBackupCodec.encode(item).content.size)
        assertEquals(23 + 1_024, ShelfBackupCodec.encode(photo).content.size)
        listOf(place, item, photo).forEach { assertEquals(it, ShelfBackupCodec.decode(ShelfBackupCodec.encode(it))) }
    }

    /** [row] is a record of the type [type] with the bytes [hex], and these bytes are [row] again. */
    private fun assertBytes(row: Record<*>, type: String, hex: String) {
        val record = ShelfBackupCodec.encode(row)
        assertEquals(type, record.type)
        assertEquals(row.record, record.fields)
        assertEquals(hex.filterNot { it == ' ' }, record.content.toHex())
        assertEquals(row, ShelfBackupCodec.decode(BackupRecord(type, row.record, hex.fromHex())))
    }

    @Test
    fun whatShelfWouldNeverWriteIsRefused() {
        val place = mapOf(
            "no content" to ByteArray(0),
            "one byte more" to placeContent() + 0,
            "one byte less" to placeContent().run { copyOf(size - 1) },
            "no name" to placeContent(name = ""),
            "a name of 61 characters" to placeContent(name = "a".repeat(61)),
            "a name of two lines" to placeContent(name = "Storage\nroom"),
            "a name with a space at its end" to placeContent(name = "Storage room "),
            "a name with a control character" to placeContent(name = "Storage\u0007room"),
            "a name that is not UTF-8" to "0002 c328".fromHex(),
        )
        val item = mapOf(
            "no content" to ByteArray(0),
            "one byte more" to itemContent() + 0,
            "one byte less" to itemContent().run { copyOf(size - 1) },
            "a place ID that is not version 4" to itemContent(placeId = "6f1c2b3a-4d5e-1f60-8a7b-9c0d1e2f3a4b"),
            "a place ID that is almost none" to itemContent(placeId = "00000000-0000-0000-0000-000000000001"),
            "0 pieces" to itemContent(pieces = 0),
            "10,000 pieces" to itemContent(pieces = 10_000),
            "65,535 pieces" to itemContent(pieces = 65_535),
            "photo changes below 0" to itemContent(photoChanges = -1),
            "no name" to itemContent(name = ""),
            "a name of 101 characters" to itemContent(name = "a".repeat(101)),
            "a name of two lines" to itemContent(name = "Folding\nchair"),
            "a name with a space in front" to itemContent(name = " Folding chair"),
            "a spot of 101 characters" to itemContent(spot = "a".repeat(101)),
            "a spot of two lines" to itemContent(spot = "Box 3\nTop shelf"),
            "a spot of a space" to itemContent(spot = " "),
            "a note of 1,001 characters" to itemContent(note = "a".repeat(1_001)),
            "a note with a line break at its end" to itemContent(note = "Lent to Nino\n"),
            "a note with \\r" to itemContent(note = "Lent\rto Nino"),
            "a name that is not UTF-8" to itemContent(name = "\u0000!").apply { this[NAME_IN_ITEM] = 0xC3.toByte() },
            "the wiped form, not deleted" to WIPED_ITEM.fromHex(),
        )
        val photo = mapOf(
            "no content" to ByteArray(0),
            "one byte more" to photoContent() + 0,
            "one byte less" to photoContent().run { copyOf(size - 1) },
            "an item ID that is not version 4" to photoContent(itemId = "7c9e6679-7425-10de-944b-e07fc1f90ae7"),
            "the item ID of no item" to photoContent(itemId = "00000000-0000-0000-0000-000000000000"),
            "position 4" to photoContent(position = 4),
            "position 255" to photoContent(position = 255),
            "a size of 0" to photoContent(size = 0),
            "a size below 0" to photoContent(size = -1),
            "a size above 10 MB" to photoContent(size = 10_000_001),
            "a key that is not a wrapped file key" to photoContent(key = KEY.copyOf().also { it[4] = 2 }),
            "a key of 49 bytes" to photoContent(key = KEY.copyOf(49)),
            "a key of 1,025 bytes" to photoContent(key = KEY.copyOf(1_025)),
            "the wiped form, not deleted" to WIPED_PHOTO.fromHex(),
        )

        mapOf("place" to place, "item" to item, "photo" to photo).forEach { (type, contents) ->
            contents.forEach { (why, content) -> assertRefused("$type: $why") { BackupRecord(type, fieldsOf(CHAIR), content) } }
        }
        val gone = fieldsOf(CHAIR, deleted = true)
        assertRefused("a deleted item that is partly wiped") { BackupRecord("item", gone, WIPED_ITEM.fromHex().apply { this[17] = 1 }) }
        assertRefused("a deleted photo that is partly wiped") { BackupRecord("photo", gone, photoContent(size = 0)) }
        assertRefused("a wiped photo of no item") { BackupRecord("photo", gone, photoContent(NO_UUID, size = 0, key = ByteArray(0))) }
    }

    @Test
    fun aRecordOfAnyTypeWithWrongFieldsIsRefused() {
        mapOf("place" to placeContent(), "item" to itemContent(), "photo" to photoContent()).forEach { (type, content) ->
            assertEquals("the content is right", CHAIR, ShelfBackupCodec.decode(BackupRecord(type, fieldsOf(CHAIR), content)).record.id)
            assertRefused("$type: an ID that is not version 4") { BackupRecord(type, fieldsOf("7c9e6679-7425-10de-944b-e07fc1f90ae7"), content) }
            assertRefused("$type: an ID in capitals") { BackupRecord(type, fieldsOf(CHAIR.uppercase()), content) }
            assertRefused("$type: a time that no record can have") { BackupRecord(type, fieldsOf(CHAIR).copy(updatedAt = -1), content) }
            assertRefused("$type under another name") { BackupRecord("things", fieldsOf(CHAIR), content) }
        }
    }

    private fun assertRefused(why: String, record: () -> BackupRecord) {
        val made = record()
        try {
            ShelfBackupCodec.decode(made)
            fail("$why is taken")
        } catch (_: UnreadableBackupException) {
            // Refused, as it must be.
        }
    }

    // A backup, and a restore of it.

    @Test
    fun aBackupComesBackOnAnotherPhoneWithEveryRecordAndPhotoByteForByte() {
        val (first, second) = twoPhones()
        val room = first.place("Storage room")
        val chair = first.item(content(placeId = room, spot = "Box 3, top shelf", pieces = 2, note = "Lent\nto Nino"), jpeg(), jpeg(300, 200, Color.BLUE))
        first.item("Drill", jpeg(200, 100))
        // Its place is gone. The item goes in as it is stored, so it goes back if the place comes back.
        val gone = first.place("Attic")
        val tent = first.item(content("Tent", placeId = gone))
        runBlocking { first.repository.deletePlace(gone) }

        assertEquals(BackupStep.Written(count = 3, files = 3, leftOut = 0), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))

        assertEquals(first.everything(), second.everything())
        assertEquals(gone, second.database.item(tent).placeId)
        assertEquals(2, second.photosOf(chair).size)
        first.photosOf(chair).zip(second.photosOf(chair)).forEach { (here, there) ->
            assertEquals(here, there)
            assertArrayEquals(first.stream(here).readBytes(), second.stream(there).readBytes())
            assertArrayEquals(first.read(here), second.read(there))
        }
        val numbers = second.database.items().all() to second.database.photos().all()
        assertEquals("restoring twice changes nothing", BackupStep.Restored, restore(second))
        assertEquals(numbers, second.database.items().all() to second.database.photos().all())
    }

    /** One table has exactly a page of records, and the other two have more. */
    @Test
    fun aBackupOfMoreRecordsThanAreReadAtATimeHoldsEachOnce() {
        val phone = phone()
        val page = ShelfBackupContent.RECORDS_AT_A_TIME
        phone.store {
            repeat(page) { take(places(), PlaceEntity(fieldsOf(idNumber(1_000L + it)), 0, "Place $it")) }
            repeat(page + 1) { take(items(), ItemEntity(fieldsOf(idNumber(2_000L + it)), 0, "Item $it", NO_PLACE, "", 1, "", 0)) }
            repeat(2 * page + 1) { take(photos(), PhotoEntity(fieldsOf(idNumber(4_000L + it)), 0, idNumber(2_000L + it % page), 0, 700, WRAPPED_KEY)) }
        }

        val sink = ListingSink().also { runBlocking { phone.content().list(it) } }

        assertEquals(4 * page + 2, sink.records.size)
        assertEquals(phone.everything(), sink.records.map(ShelfBackupCodec::decode).toSet())
        assertEquals("no stream is there", 2L * page + 1, sink.leftOut)
        assertEquals(0L, sink.bytes)
    }

    @Test
    fun aPhotoThatIsNotOnThePhoneOrHasAnotherLengthIsLeftOutAndItsRecordGoesIn() {
        val (first, second) = twoPhones()
        val chair = first.item("Folding chair", jpeg(), jpeg(320, 240), jpeg(200, 100))
        val (gone, cut, whole) = first.photosOf(chair)
        assertTrue(first.stream(gone).delete())
        RandomAccessFile(first.stream(cut), "rw").use { it.setLength(it.length() - 1) }

        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 2), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))

        assertEquals(listOf(gone, cut, whole), second.photosOf(chair))
        assertEquals(listOf(FileState.NOT_ON_PHONE, FileState.NOT_ON_PHONE, FileState.READY), listOf(gone, cut, whole).map(second::stateOf))
    }

    @Test
    fun theNewPhotosOfAnOpenFormAreNotInABackup() {
        val (first, second) = twoPhones()
        val chair = first.item("Folding chair", jpeg())
        val waiting = first.newPhoto()

        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 0), backUp(first))
        assertTrue("the form keeps it", first.store.isWhole(waiting.id, waiting.size))
        assertEquals(BackupStep.Restored, restore(second))

        assertEquals(first.photosOf(chair), second.photosOf(chair))
        assertFalse(second.store.has(waiting.id))
    }

    /** As sync could bring them: a photo before its item. */
    @Test
    fun aPhotoWhoseItemIsNotOnThisPhoneIsLeftOutWithItsStream() {
        val (first, second) = twoPhones()
        first.item("Folding chair")
        first.store { take(photos(), PhotoEntity(fieldsOf(PHOTO), 0, CHAIR, position = 0, size = 2_400, wrappedKey = WRAPPED_KEY)) }
        first.store.folder.mkdirs()
        first.store.stream(PHOTO).writeBytes(STREAM)

        assertEquals(BackupStep.Written(count = 1, files = 0, leftOut = 0), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))

        assertEquals(emptyList<PhotoEntity>(), second.database.photos().all())
        assertFalse(second.store.has(PHOTO))
    }

    /** The one with its item deleted is wiped, and its item too, so both are in the backup. */
    @Test
    fun aBackupHoldsWhatIsDeletedOnlyWiped() {
        val (first, second) = twoPhones()
        val chair = first.item(content(note = "Lent to Nino"), jpeg())
        val photo = first.photosOf(chair).single()
        val room = first.place("Storage room")
        // Shelf was stopped before the Undo of either ended.
        first.delete(chair)
        runBlocking { first.repository.deletePlace(room) }

        assertEquals(BackupStep.Written(count = 0, files = 0, leftOut = 0), backUp(first))
        assertFalse("the stream went with the wipe", first.store.has(photo.id))
        assertEquals(BackupStep.Restored, restore(second))

        assertEquals(first.everything(), second.everything())
        assertEquals("", second.database.item(chair).name)
        assertEquals("", second.database.place(room).name)
        assertEquals(0L, second.database.photo(photo.id).size)
    }

    /**
     * Each type alone, and deleted right before the records are read: a
     * look for what is not wiped that came earlier would miss it.
     */
    @Test
    fun aRecordDeletedRightBeforeTheRecordsAreReadStopsTheBackup() {
        listOf("place", "item", "photo").forEach { type ->
            val driver = BeforeATransaction()
            val phone = ShelfPhone(temporary.newFolder(), database = memoryDatabase(driver)).also { phones += it }
            phone.item(content(placeId = phone.place("Storage room")), jpeg())
            val sink = ListingSink()

            driver.next = { it.execSQL("UPDATE $type SET deletedAt = updatedAt") }
            assertThrows(type, NotWipedException::class.java) { runBlocking { phone.content().list(sink) } }

            assertNull("the deletion came", driver.next)
            assertEquals("nothing was listed", 0, sink.records.size)
        }
    }

    /** Each stream that a backup gives must be there until it was read, also if its photo is removed meanwhile. */
    @Test
    fun whileABackupIsWrittenNoStreamGoes() {
        val phone = phone()
        val chair = phone.item("Folding chair", jpeg(), jpeg(200, 100))
        val photos = phone.photosOf(chair)
        var removal: CompletableFuture<Void>? = null
        val sink = object : ListingSink() {
            override suspend fun file(id: String, length: Long, content: InputStream) {
                if (removal == null) {
                    removal = CompletableFuture.runAsync { phone.change(chair, ItemEdit(photos = PhotoEdit(removed = photos.map { it.id }.toSet()))) }
                    eventually { phone.database.photos().all().all { it.size == 0L } }
                    stays { photos.all { phone.store.has(it.id) } }
                }
                super.file(id, length, content)
            }
        }

        runBlocking { phone.content().list(sink) }

        assertEquals(photos.map { it.id }.toSet(), sink.files.map { it.first }.toSet())
        checkNotNull(removal).get(30, TimeUnit.SECONDS)
        assertTrue("then they go", photos.none { phone.store.has(it.id) })
    }

    @Test
    fun aBackupStopsWhenTheStreamsOrTheCaptureFilesCannotBeRemoved() {
        val phone = phone().also { it.giveKeys() }
        phone.item("Folding chair")
        // Something that cannot be listed stands where the folder of the streams goes: the sweep cannot tell what is in it.
        phone.store.folder.deleteRecursively()
        phone.store.folder.writeBytes(ByteArray(1))
        val left = File(phone.services.camera.folder, "left.jpg").apply { parentFile?.mkdirs() }
        left.writeBytes(ByteArray(1))

        assertEquals(BackupStep.NotWiped, backUp(phone))
        assertFalse("no backup is written", TestDocuments.file(DOCUMENT_NAME).exists())
        assertFalse("what the camera left goes all the same", left.exists())

        assertTrue(phone.store.folder.delete())
        // A folder that is not empty cannot be deleted as a capture file.
        File(left, "other").apply { parentFile?.mkdirs() }.writeBytes(ByteArray(1))
        assertEquals(BackupStep.NotWiped, backUp(phone))
        left.deleteRecursively()
        assertEquals(BackupStep.Written(count = 1, files = 0, leftOut = 0), backUp(phone))
    }

    // What a restore refuses.

    @Test
    fun theCheckAndARestoreRefuseWhatDoesNotFitTogetherAndNothingChanges() {
        val phone = phone().also { it.giveKeys() }
        phone.item(content("Kept", placeId = phone.place("Storage room")), jpeg())
        val before = phone.everything()
        val room = BackupRecord("place", fieldsOf(ROOM), placeContent())
        val chair = BackupRecord("item", fieldsOf(CHAIR), itemContent())
        val photo = BackupRecord("photo", fieldsOf(PHOTO), photoContent())
        val wipedPhoto = BackupRecord("photo", fieldsOf(PHOTO, deleted = true), WIPED_PHOTO.fromHex())
        val cases = mapOf(
            "a place ID that is there twice" to handMade(listOf(room, chair, room)),
            "an item ID that is there twice" to handMade(listOf(chair, chair)),
            "a photo ID that is there twice" to handMade(listOf(chair, photo, photo)),
            "a photo whose item is not in the backup" to handMade(listOf(chair, BackupRecord("photo", fieldsOf(PHOTO), photoContent(SECOND_CHAIR)))),
            "a wiped photo whose item is not in the backup" to handMade(listOf(room, wipedPhoto)),
            "a photo whose item is only a place" to handMade(listOf(BackupRecord("place", fieldsOf(CHAIR), placeContent()), photo)),
            "a value outside its limits, last" to handMade(listOf(room, chair, BackupRecord("photo", fieldsOf(PHOTO), photoContent(position = 4)))),
            "another record type" to handMade(listOf(chair, BackupRecord("note", fieldsOf(PHOTO), ByteArray(4)))),
            "a file of no photo" to handMade(listOf(chair), listOf(PHOTO to STREAM)),
            "a file under the ID of the item" to handMade(listOf(chair, photo), listOf(CHAIR to STREAM)),
            "a file that is there twice" to handMade(listOf(chair, photo), listOf(PHOTO to STREAM, PHOTO to STREAM)),
            "a file of another length" to handMade(listOf(chair, photo), listOf(PHOTO to STREAM + 0)),
            "a file of a wiped photo" to handMade(listOf(chair, wipedPhoto), listOf(PHOTO to ByteArray(StreamLength.of(0).toInt()))),
        )

        cases.forEach { (why, content) ->
            val written = writeBackup(phone.keys.crypto, ShelfServices.APP_NAME, content, phone.clock, document)
            assertEquals("$why: before the question", BackupStep.Unreadable, runBlocking { phone.services.backups.look(document) {} })
            // As if the check had taken it: what the restore refuses by itself.
            val asked = BackupStep.Question(
                LocalDateTime.MIN,
                count = 0,
                backup = BackupSummary(ShelfBackupContent.DATA_VERSION, written.madeAt, written.records, written.files, written.notDeleted),
            )
            assertEquals("$why: by the restore", BackupStep.Unreadable, runBlocking { phone.services.backups.restore(document, asked) {} })
            assertEquals("$why: nothing changes", before, phone.everything())
            assertFalse("$why: no stream moves in", phone.store.has(PHOTO) || phone.store.has(CHAIR))
        }
        writeBackup(phone.keys.crypto, ShelfServices.APP_NAME, handMade(listOf(chair), dataVersion = 2), phone.clock, document)
        assertEquals(BackupStep.Refused(BackupAnswer.NewerVersion), restore(phone))
        assertThrows(UnreadableBackupException::class.java) { ShelfBackupChecks(dataVersion = 0) }
    }

    /** The order of the records in a backup means nothing. A place can be missing, and one ID can be used in two types. */
    @Test
    fun aBackupInAnotherOrderAndWithoutThePlaceOfAnItemIsTaken() {
        val phone = phone().also { it.giveKeys() }
        val records = listOf(
            BackupRecord("photo", fieldsOf(PHOTO), photoContent()),
            BackupRecord("item", fieldsOf(CHAIR), itemContent(placeId = ROOM)),
            BackupRecord("place", fieldsOf(CHAIR), placeContent()),
        )
        writeBackup(phone.keys.crypto, ShelfServices.APP_NAME, handMade(records, listOf(PHOTO to STREAM)), phone.clock, document)

        assertEquals(BackupStep.Restored, restore(phone))

        assertEquals(records.map(ShelfBackupCodec::decode).toSet(), phone.everything())
        assertTrue(phone.store.isWhole(PHOTO, 2_400))
    }

    // What a restore brings.

    /** The limits stop only an add, never a restore. */
    @Test
    fun aRestoreBringsMoreThanAnAddWould() {
        val phone = phone().also { it.giveKeys() }
        val photos = List(ShelfLimits.MOST_PHOTOS + 1) { idNumber(it + 1L) }
        val places = List(ShelfLimits.MOST_PLACES + 1) { BackupRecord("place", fieldsOf(idNumber(it + 1L)), placeContent()) }
        val records = places + BackupRecord("item", fieldsOf(CHAIR), itemContent()) + photos.map { BackupRecord("photo", fieldsOf(it), photoContent()) }
        writeBackup(phone.keys.crypto, ShelfServices.APP_NAME, handMade(records, photos.map { it to STREAM }), phone.clock, document)

        assertEquals(BackupStep.Restored, restore(phone))

        assertEquals(photos.toSet(), phone.photosOf(CHAIR).map { it.id }.toSet())
        assertTrue(photos.all { phone.store.isWhole(it, 2_400) })
        assertEquals(places.size, phone.database.places().all().size)
    }

    @Test
    fun afterARestoreAPhotoOlderThanItsDeletedItemGoesWithTheItemsTimeAndOneAsNewAsTheDeletionStays() {
        val phone = phone().also { it.giveKeys() }
        val deleted = aBackupOfAnItemDeletedAfterItsPhotoWasAdded(phone)

        assertEquals(BackupStep.Restored, restore(phone))

        val older = phone.database.photo(PHOTO)
        assertEquals("the item's time, not the clock's", deleted.copy(id = PHOTO), older.record)
        assertEquals(ShelfRules.wiped(older), older)
        assertFalse(phone.store.has(PHOTO))
        assertFalse("with the item's time it would lose the tie in sync: it stays", phone.database.photo(SECOND_PHOTO).record.isDeleted)
        assertTrue(phone.store.has(SECOND_PHOTO))
        assertEquals("", phone.database.item(CHAIR).name)
    }

    @Test
    fun aPhotoThatCannotMoveInButGoesWithItsDeletedItemEndsAsAnyRestore() {
        val phone = phone().also { it.giveKeys() }
        aBackupOfAnItemDeletedAfterItsPhotoWasAdded(phone)
        // The sweep deletes the photo with its item, so a second restore would bring nothing.
        blockTheStream(phone, PHOTO)

        assertEquals(BackupStep.Restored, restore(phone))

        assertTrue(phone.database.photo(PHOTO).record.isDeleted)
        assertTrue("the other photo moved in", phone.store.isWhole(SECOND_PHOTO, 2_400))
    }

    /**
     * Writes, with the keys of [phone], a backup of a Shelf that deleted
     * the item CHAIR with its content, after its PHOTO was added. Its
     * SECOND_PHOTO has the very time of the deletion. Gives the fields of
     * the item.
     */
    private fun aBackupOfAnItemDeletedAfterItsPhotoWasAdded(phone: ShelfPhone): RecordFields {
        val deleted = fieldsOf(CHAIR, later = 2, deleted = true)
        val records = listOf(
            BackupRecord("item", deleted, itemContent()),
            BackupRecord("photo", fieldsOf(PHOTO), photoContent()),
            BackupRecord("photo", fieldsOf(SECOND_PHOTO, later = 2), photoContent(position = 1)),
        )
        writeBackup(phone.keys.crypto, ShelfServices.APP_NAME, handMade(records, listOf(PHOTO to STREAM, SECOND_PHOTO to STREAM)), phone.clock, document)
        return deleted
    }

    @Test
    fun aStreamMovesInOnlyForAPhotoThatIsNotDeletedAndHasNoWholeOne() {
        val (first, second) = twoPhones()
        val chair = first.item("Folding chair", jpeg(), jpeg(320, 240), jpeg(200, 100), jpeg(100, 100))
        val (gone, cut, removed, kept) = first.photosOf(chair)
        backUp(first)
        restore(second)
        // On the second phone one stream is gone and one is cut. One photo was removed, a newer edit. The last is whole, with other bytes, to show that it stays.
        assertTrue(second.stream(gone).delete())
        RandomAccessFile(second.stream(cut), "rw").use { it.setLength(10) }
        second.clock.advanceBy(60_000)
        second.change(chair, ItemEdit(photos = PhotoEdit(removed = setOf(removed.id))))
        val other = ByteArray(StreamLength.of(kept.size).toInt()) { 7 }
        second.stream(kept).writeBytes(other)

        assertEquals(BackupStep.Restored, restore(second))

        assertArrayEquals("the missing one moves in", first.read(gone), second.read(gone))
        assertArrayEquals("one of another length is replaced", first.read(cut), second.read(cut))
        assertEquals("the newer removal stays", listOf(gone, cut, kept), second.photosOf(chair))
        assertFalse("its stream does not come back", second.store.has(removed.id))
        assertArrayEquals("a whole one is not replaced", other, second.stream(kept).readBytes())
    }

    /** Deleted here with its Undo still open: its record is newer than the backup's, and not wiped yet. */
    @Test
    fun theStreamOfAPhotoThatIsDeletedHereDoesNotMoveIn() {
        val phone = phone()
        val chair = phone.item("Folding chair", jpeg())
        val photo = phone.photosOf(chair).single()
        val backup = ListingSink().also { runBlocking { phone.content().list(it) } }
        phone.delete(chair)
        assertTrue(phone.stream(photo).delete())

        runBlocking { phone.content(afterRestore = {}).restore(ListedBackup(backup.records, backup.files, temporary.newFolder())) }

        assertEquals("it is not wiped", photo.size, phone.database.photo(photo.id).size)
        assertFalse(phone.store.has(photo.id))
    }

    /** **Undo** makes the record of a photo newer than the one in the backup, but its key and its bytes stay: the stream of the backup is still its stream. */
    @Test
    fun theMissingPhotosOfAnItemThatWasDeletedAndBroughtBackComeBack() {
        val phone = phone().also { it.giveKeys() }
        val chair = phone.item("Folding chair", jpeg(), jpeg(320, 240))
        val (gone, cut) = phone.photosOf(chair)
        val bytes = listOf(gone, cut).map(phone::read)
        backUp(phone)
        assertTrue(phone.stream(gone).delete())
        RandomAccessFile(phone.stream(cut), "rw").use { it.setLength(10) }
        phone.clock.advanceBy(60_000)
        val undo = phone.delete(chair)
        runBlocking { phone.repository.undo(undo) }
        val before = phone.everything()
        assertTrue(before.all { it.record.updatedAt >= NOW + 60_000 })

        assertEquals(BackupStep.Restored, restore(phone))

        assertEquals("the newer records stay", before, phone.everything())
        listOf(gone, cut).zip(bytes).forEach { (photo, was) -> assertArrayEquals(was, phone.read(photo)) }
    }

    /** The `id` of a photo has one content for good, so no Shelf writes this. If it comes, the stream is not the photo's. */
    @Test
    fun aStreamThatIsNotAsLongAsTheStoredRecordSaysDoesNotMoveIn() {
        val phone = phone().also { it.giveKeys() }
        val chair = BackupRecord("item", fieldsOf(CHAIR), itemContent())
        val newer = BackupRecord("photo", fieldsOf(PHOTO, later = 2), photoContent(size = 700))
        writeBackup(phone.keys.crypto, ShelfServices.APP_NAME, handMade(listOf(chair, newer)), phone.clock, document)
        assertEquals(BackupStep.Restored, restore(phone))
        val older = BackupRecord("photo", fieldsOf(PHOTO), photoContent())
        writeBackup(phone.keys.crypto, ShelfServices.APP_NAME, handMade(listOf(chair, older), listOf(PHOTO to STREAM)), phone.clock, document)

        assertEquals(BackupStep.Restored, restore(phone))

        assertEquals(700L, phone.database.photo(PHOTO).size)
        assertFalse(phone.store.has(PHOTO))
    }

    @Test
    fun aWipedItemComesBackWithTheNewerEditOfAnotherPhoneAndOnlyItsNewerPhotos() {
        val (first, second) = twoPhones()
        val chair = first.item("Folding chair", jpeg())
        val old = first.photosOf(chair).single()
        backUp(first)
        restore(second)
        listOf(first, second).forEach { it.clock.advanceBy(60_000) }
        val undo = second.delete(chair)
        runBlocking { second.repository.wipe(undo) }
        first.clock.advanceBy(60_000)
        val new = first.newPhoto(jpeg(320, 240))
        first.change(chair, ItemEdit(note = "Mended", photos = PhotoEdit(new = listOf(new))))
        backUp(first)

        assertEquals(BackupStep.Restored, restore(second))

        assertEquals("Mended", second.database.item(chair).note)
        val back = second.photosOf(chair).single()
        assertEquals(new.id, back.id)
        assertArrayEquals(first.read(back), second.read(back))
        assertTrue("the one that the first phone did not touch stays deleted", second.database.photo(old.id).record.isDeleted)
    }

    // What cannot move in.

    /** A folder that is not empty stands where the stream [id] goes on [phone], so its rename fails. */
    private fun blockTheStream(phone: ShelfPhone, id: String): File = phone.store.stream(id).also {
        it.delete()
        it.mkdirs()
        File(it, "other").writeBytes(ByteArray(1))
    }

    @Test
    fun aPhotoThatCannotMoveInIsNamedAtTheEndAndRestoringAgainBringsIt() {
        val (first, second) = twoPhones()
        val chair = first.item("Folding chair", jpeg(), jpeg(320, 240))
        val (blocked, other) = first.photosOf(chair)
        backUp(first)
        val inTheWay = blockTheStream(second, blocked.id)

        assertEquals(BackupStep.RestoredFilesLeft, restore(second))

        assertEquals(first.everything(), second.everything())
        assertEquals(FileState.NOT_ON_PHONE, second.stateOf(blocked))
        assertArrayEquals("the other photo moved in", first.read(other), second.read(other))
        inTheWay.deleteRecursively()
        assertEquals(BackupStep.Restored, restore(second))
        assertArrayEquals(first.read(blocked), second.read(blocked))
    }

    /** The streams are held, so the restore waits after its transaction. [meanwhile] runs then, before the streams move in. */
    private fun restoreHeld(phone: ShelfPhone, meanwhile: () -> Unit): BackupStep {
        runBlocking { phone.repository.files.removals.lock() }
        val ending = CompletableFuture.supplyAsync { restore(phone) }
        eventually { phone.database.items().all().isNotEmpty() }
        meanwhile()
        phone.repository.files.removals.unlock()
        return ending.get(30, TimeUnit.SECONDS)
    }

    /** "Nothing in Shelf has changed" would be wrong from the end of the transaction on. */
    @Test
    fun aRestoreThatCannotReadItsPhotosAfterItsTransactionStillSaysThatSomeAreLeft() {
        val (first, second) = twoPhones()
        val chair = first.item("Folding chair", jpeg())
        backUp(first)
        blockTheStream(second, first.photosOf(chair).single().id)

        assertEquals(BackupStep.RestoredFilesLeft, restoreHeld(second) { second.database.refuseReadsOfShown("photo") })

        assertEquals("Folding chair", second.database.item(chair).name)
    }

    @Test
    fun aRestoreWhoseStreamsCannotBeReadKeepsItsRecordsAndSweepsAndSaysSo() {
        val (first, second) = twoPhones()
        val chair = first.item("Folding chair", jpeg())
        backUp(first)
        // A stream that no record names: the sweep after a restore removes it.
        val stray = second.store.stream(UUID.randomUUID().toString()).apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(10))
        }

        assertEquals(BackupStep.RestoredFilesLeft, restoreHeld(second) { second.stagingFolder.listFiles().orEmpty().forEach { it.deleteRecursively() } })

        assertEquals(first.everything(), second.everything())
        assertEquals(FileState.NOT_ON_PHONE, second.stateOf(second.photosOf(chair).single()))
        assertFalse("the sweep ran", stray.exists())
    }

    @Test
    fun aPhotoThatAReadFoundDamagedIsReadyOnceItsWholeStreamMovedInAlsoIfTheMoveThenThrows() {
        listOf(false, true).forEach { throws ->
            val phone = phone().also { it.giveKeys() }
            val chair = phone.item("Folding chair", jpeg())
            val photo = phone.photosOf(chair).single()
            val bytes = phone.read(photo)
            val backup = ListingSink().also { runBlocking { phone.content().list(it) } }
            RandomAccessFile(phone.stream(photo), "rw").use { it.setLength(it.length() - 1) }
            // A row's image meets the damage, and the reader remembers it while Shelf runs.
            assertNull(runBlocking { phone.services.images.decode(photo.id, photo.size, 100) })
            assertEquals(FileState.DAMAGED, phone.stateOf(photo))
            val listed = ListedBackup(backup.records, backup.files, temporary.newFolder())
            val flushFails = object : CheckedBackup by listed {
                override suspend fun forEachFile(action: suspend (CheckedFile) -> Unit) = listed.forEachFile { file ->
                    action(object : CheckedFile by file {
                        override fun moveTo(target: File) {
                            file.moveTo(target)
                            if (throws) throw IOException("The folder could not be flushed")
                        }
                    })
                }
            }

            runBlocking { phone.content().restore(flushFails) }

            assertEquals(FileState.READY, phone.stateOf(photo))
            assertArrayEquals(bytes, phone.read(photo))
        }
    }

    // The rest.

    @Test
    fun aBackupAndARestoreTellHowFarTheyHaveCome() {
        val (first, second) = twoPhones()
        first.item("Folding chair", jpeg(2_000, 1_500), jpeg(200, 100))
        val writing = mutableListOf<BackupStep>()
        val restoring = mutableListOf<BackupStep>()

        val written = runBlocking { first.services.backups.write(document) { writing += it } }
        val question = runBlocking { second.services.backups.look(document) { restoring += it } } as BackupStep.Question
        val restored = runBlocking { second.services.backups.restore(document, question) { restoring += it } }

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 0), written)
        assertEquals("one item with two photos", 1L to 2L, question.count to question.backup.files)
        assertEquals(BackupStep.Restored, restored)
        val percents = writing.filterIsInstance<BackupStep.Writing>().map { it.percent }
        assertEquals("a total, once the photos are counted", listOf(null, 0), percents.take(2))
        assertEquals(100, percents.last())
        assertEquals(100, restoring.filterIsInstance<BackupStep.Restoring>().last().percent)
    }

    @Test
    fun aBackupMovesTheKeysOfOlderPhotosFirstSoThatAnotherPhoneOpensThem() {
        val first = phone()
        // Made before the recovery key: its key is sealed by a key of this phone only.
        val chair = first.item("Folding chair", jpeg())
        val sealed = first.database.photos().all().single().wrappedKey
        val second = phone().also { it.giveKeys(first.giveKeys()) }
        assertTrue(first.keys.crypto.setup.fileKeyMoveIsPending())

        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 0), backUp(first))

        assertFalse(first.keys.crypto.setup.fileKeyMoveIsPending())
        assertNotEquals(sealed.toHex(), first.database.photos().all().single().wrappedKey.toHex())
        assertEquals(BackupStep.Restored, restore(second))
        val photo = second.photosOf(chair).single()
        assertArrayEquals(first.read(photo), second.read(photo))
    }

    /** Without the end of the move no other phone could open the photos of the backup. */
    @Test
    fun aMoveOfTheKeysThatCannotEndStopsTheBackup() {
        val phone = phone()
        val chair = phone.item("Folding chair", jpeg())
        phone.damageKey(phone.photosOf(chair).single().id, KEY)
        phone.giveKeys()

        assertEquals(BackupStep.FilesStillMoving, backUp(phone))
        assertFalse(TestDocuments.file(DOCUMENT_NAME).exists())
    }

    /** Stores many records at once, in one transaction. */
    private fun ShelfPhone.store(take: suspend Store.() -> Unit) = runBlocking {
        database.withWriteTransaction { Store(this@store).take() }
    }

    private class Store(private val phone: ShelfPhone) {
        fun places() = phone.database.places()

        fun items() = phone.database.items()

        fun photos() = phone.database.photos()

        suspend fun <T : Record<T>> take(dao: RecordDao<T>, row: T) = RecordWriter(phone.database, dao, phone.clock, IdSource.RandomUuid).takeFromBackup(row)
    }

    private companion object {
        // The IDs of the example in the specification.
        const val ROOM = "6f1c2b3a-4d5e-4f60-8a7b-9c0d1e2f3a4b"
        const val CHAIR = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        const val SECOND_CHAIR = "7c9e6679-7425-40de-944b-e07fc1f90ae8"
        const val PHOTO = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
        const val SECOND_PHOTO = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e100"
        const val NO_UUID = "00000000-0000-0000-0000-000000000000"
        const val NO_ID = "00000000000000000000000000000000"
        const val WIPED_ITEM = "$NO_ID 0000 00000000 0000 0000 0000"
        const val WIPED_PHOTO = "7c9e6679742540de944be07fc1f90ae7 00 00000000 0000"

        /** Where the name of an item starts in its content. */
        const val NAME_IN_ITEM = 24

        /** The name that Shelf suggests on the day of the tests. */
        const val DOCUMENT_NAME = "shelf-2026-12-16.shkbackup"

        /** A wrapped file key of 173 bytes, as `core/crypto` makes them, as in the example. Nothing opens it. */
        val KEY: ByteArray = byteArrayOf(0x53, 0x48, 0x4B, 0x01, 0x04, 0x01) + ByteArray(167) { (it + 1).toByte() }

        /** The stream of a photo of 2,400 bytes. Nothing opens it. */
        val STREAM = ByteArray(StreamLength.of(2_400).toInt()) { (it % 251).toByte() }

        private fun ByteBuffer.put(id: String): ByteBuffer = UUID.fromString(id).let { putLong(it.mostSignificantBits).putLong(it.leastSignificantBits) }

        private fun ByteBuffer.putText(text: String): ByteBuffer = text.toByteArray().let { putShort(it.size.toShort()).put(it) }

        private fun ByteBuffer.written(): ByteArray = array().copyOf(position())

        // The contents that a backup could hold, written here from the specification and not by the code of Shelf.

        fun placeContent(name: String = "Storage room"): ByteArray = ByteBuffer.allocate(8_000).putText(name).written()

        fun itemContent(
            placeId: String = NO_UUID,
            pieces: Int = 1,
            photoChanges: Int = 0,
            name: String = "Folding chair",
            spot: String = "",
            note: String = "",
        ): ByteArray = ByteBuffer.allocate(8_000).put(placeId).putShort(pieces.toShort()).putInt(photoChanges).putText(name).putText(spot).putText(note).written()

        fun photoContent(itemId: String = CHAIR, position: Int = 0, size: Int = 2_400, key: ByteArray = KEY): ByteArray =
            ByteBuffer.allocate(8_000).put(itemId).put(position.toByte()).putInt(size).putShort(key.size.toShort()).put(key).written()
    }
}
