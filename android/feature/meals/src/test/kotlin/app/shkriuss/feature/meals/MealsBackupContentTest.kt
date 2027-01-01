package app.shkriuss.feature.meals

import android.net.Uri
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.sqlite.execSQL
import app.shkriuss.core.backup.BackupAnswer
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
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.core.testing.BeforeATransaction
import app.shkriuss.core.testing.OlderTexts
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.jpeg
import app.shkriuss.core.testing.pickerDocumentsIn
import app.shkriuss.core.testing.writeBackup
import app.shkriuss.feature.meals.data.MealEntity
import app.shkriuss.feature.meals.data.PhotoEntity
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
 * Meals' records and photos in a backup and out of one
 * (docs/apps/meals/spec.md, "Backup contents"): the bytes of each record,
 * a backup that comes back on another phone byte for byte, the photos that
 * are left out, the wipe before a backup, everything a restore refuses,
 * and which streams move in after it. Every backup here goes through
 * `Backups` of `core/backup`, with real keys, to a document of a test
 * file picker.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MealsBackupContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = clockAt()
    private val phones = mutableListOf<MealsPhone>()
    private val document = TestDocuments.uri(DOCUMENT_NAME)

    @Before
    fun aFilePickerWithAFolder() = pickerDocumentsIn(temporary.newFolder())

    @After
    fun closeTheDatabases() = phones.forEach { it.close() }

    /** A phone with Meals on the same clock as every other phone of the test. */
    private fun phone(): MealsPhone = MealsPhone(temporary.newFolder(), clock).also { phones += it }

    /** Two phones with the same recovery key. */
    private fun twoPhones(): Pair<MealsPhone, MealsPhone> {
        val first = phone()
        val second = phone()
        second.giveKeys(first.giveKeys())
        return first to second
    }

    private fun backUp(phone: MealsPhone, to: Uri = document): BackupStep = runBlocking { phone.services.backups.write(to) {} }

    /** Restores [from] on [phone] as Settings does: the check and its question first. */
    private fun restore(phone: MealsPhone, from: Uri = document): BackupStep = runBlocking {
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
    private fun restoreWithoutTheCheck(phone: MealsPhone, written: ExportResult.Written, from: Uri = document): BackupStep = runBlocking {
        val backup = BackupSummary(MealsBackupContent.DATA_VERSION, written.madeAt, written.records, written.files, written.notDeleted)
        phone.services.backups.restore(from, BackupStep.Question(LocalDateTime.MIN, count = 0, backup = backup)) {}
    }

    private fun later() = clock.advanceBy(60_000)

    /** The rows of [rows] without their change numbers, which each phone gives on its own. */
    private fun <T> withoutChangeNumbers(rows: List<T>, strip: (T) -> T): Set<T> = rows.map(strip).toSet()

    private fun mealsOf(phone: MealsPhone) = withoutChangeNumbers(phone.meals()) { it.copy(changeNumber = 0) }

    private fun photosOf(phone: MealsPhone) = withoutChangeNumbers(phone.photos()) { it.copy(changeNumber = 0) }

    // The content of each record.

    @Test
    fun theContentOfEachRecordIsAsTheSpecSaysWithItsExample() {
        // The spec's example: the lunch "Khachapuri" on 2026-12-16 at 13:05, and its photo of 512,000 bytes.
        val meal = MealEntity(fieldsOf(LUNCH), 0, kind = 1, name = "Khachapuri", day = 20_803, minuteOfDay = 785, note = "With an egg", photoChanges = 1)
        val photo = PhotoEntity(fieldsOf(PHOTO), 0, LUNCH, position = 0, size = 512_000, wrappedKey = KEY)

        val mealContent = MealsBackupCodec.encode(meal)
        val photoContent = MealsBackupCodec.encode(photo)

        assertEquals("meal", mealContent.type)
        assertEquals(
            "01" + "00005143" + "0311" + "00000001" + "000a" + "4b686163686170757269" + "000b" + "5769746820616e20656767",
            mealContent.content.toHex(),
        )
        assertEquals("15 + n + m", 15 + 10 + 11, mealContent.content.size)
        assertEquals("photo", photoContent.type)
        assertEquals("7c9e6679742540de944be07fc1f90ae7" + "00" + "0007d000" + "00ad" + KEY.toHex(), photoContent.content.toHex())
        assertTrue(photoContent.content.toHex().startsWith("7c9e6679742540de944be07fc1f90ae7000007d00000ad53484b010401"))
        assertEquals("23 + k", 23 + 173, photoContent.content.size)
        assertEquals(meal, MealsBackupCodec.decodeMeal(mealContent))
        assertEquals(photo, MealsBackupCodec.decodePhoto(photoContent))
    }

    @Test
    fun theWipedFormsAreAsTheSpecSays() {
        val deleted = fieldsOf(LUNCH, deletedAt = NOW)
        val meal = MealRules.wiped(MealEntity(deleted, 0, kind = 1, name = "Khachapuri", day = 20_803, minuteOfDay = 785, note = "An egg", photoChanges = 3))
        val photo = MealRules.wiped(PhotoEntity(deleted.copy(id = PHOTO), 0, LUNCH, position = 2, size = 512_000, wrappedKey = KEY))

        assertEquals("00" + "00000000" + "0000" + "00000000" + "0000" + "0000", MealsBackupCodec.encode(meal).content.toHex())
        assertEquals("7c9e6679742540de944be07fc1f90ae7" + "00" + "00000000" + "0000", MealsBackupCodec.encode(photo).content.toHex())
        assertEquals(meal, MealsBackupCodec.decodeMeal(MealsBackupCodec.encode(meal)))
        assertEquals(photo, MealsBackupCodec.decodePhoto(MealsBackupCodec.encode(photo)))
    }

    @Test
    fun aRecordWithAValueOutsideItsLimitsIsRefused() {
        val meal = MealsBackupCodec.encode(MealEntity(fieldsOf(LUNCH), 0, kind = 1, name = "Soup", day = 20_803, minuteOfDay = 785, note = "", photoChanges = 0))
        val photo = MealsBackupCodec.encode(PhotoEntity(fieldsOf(PHOTO), 0, LUNCH, position = 0, size = 2_400, wrappedKey = KEY))
        val mealCases = mapOf(
            "kind 4" to mealContent(kind = 4),
            "a day below 0" to mealContent(day = -1),
            "a day after 9999-12-31" to mealContent(day = 2_932_897),
            "minute 1440" to mealContent(minute = 1_440),
            "photoChanges below 0" to mealContent(photoChanges = -1),
            "one byte more" to meal.content + 0,
            "one byte less" to meal.content.copyOf(meal.content.size - 1),
            "no content" to ByteArray(0),
            "a name with a line break" to mealContent(name = "So\nup".toByteArray()),
            "a name with a space at its end" to mealContent(name = "Soup ".toByteArray()),
            "a name with a control character" to mealContent(name = "So\u0007up".toByteArray()),
            "a name of 101 characters" to mealContent(name = "a".repeat(101).toByteArray()),
            "a name longer than 400 bytes" to mealContent(name = "😀".repeat(100).toByteArray() + "a".toByteArray()),
            "a name that is not UTF-8" to mealContent(name = byteArrayOf(0xC3.toByte(), 0x28)),
            "a note with a control character" to mealContent(note = "An\u0007egg".toByteArray()),
            "a note with \\r" to mealContent(note = "An\regg".toByteArray()),
            "a note with a line break at its end" to mealContent(note = "An egg\n".toByteArray()),
            "a note of 501 characters" to mealContent(note = "a".repeat(501).toByteArray()),
            "a note longer than 2,000 bytes" to mealContent(note = "😀".repeat(500).toByteArray() + "a".toByteArray()),
            "a note that is not UTF-8" to mealContent(note = byteArrayOf(0xC3.toByte(), 0x28)),
        )
        val photoCases = mapOf(
            "one byte more" to photo.content + 0,
            "one byte less" to photo.content.copyOf(photo.content.size - 1),
            "a meal ID that is not version 4" to photo.content.copyOf().also { it[6] = 0x10 },
            "position 4" to photoContent(position = 4),
            "a size of 0" to photoContent(size = 0),
            "a size above 10 MB" to photoContent(size = 10_000_001),
            "a size below 0" to photoContent(size = -1),
            "a key that is not a wrapped file key" to photoContent(key = KEY.copyOf().also { it[4] = 2 }),
            "a key of 49 bytes" to photoContent(key = KEY.copyOf(49)),
            "a key of 1,025 bytes" to photoContent(key = KEY + ByteArray(1_025 - KEY.size)),
            "the wiped form, not deleted" to wipedPhotoContent(LUNCH),
        )

        mealCases.forEach { (why, content) -> assertRefused(why) { MealsBackupCodec.decodeMeal(BackupRecord("meal", meal.fields, content)) } }
        photoCases.forEach { (why, content) -> assertRefused(why) { MealsBackupCodec.decodePhoto(BackupRecord("photo", photo.fields, content)) } }
        val deleted = photo.fields.copy(deletedAt = NOW)
        assertRefused("a deleted photo that is partly wiped") {
            MealsBackupCodec.decodePhoto(BackupRecord("photo", deleted, photoContent(size = 0)))
        }
        assertRefused("a time no record can hold") {
            MealsBackupCodec.decodeMeal(BackupRecord("meal", meal.fields.copy(updatedAt = -1), meal.content))
        }
        assertRefused("another type") { MealsBackupCodec.decodeMeal(BackupRecord("photo", meal.fields, meal.content)) }
        assertRefused("another type") { MealsBackupCodec.decodePhoto(BackupRecord("meal", photo.fields, photo.content)) }
    }

    @Test
    fun theLimitsThemselvesAreTaken() {
        val longest = MealEntity(
            fieldsOf(LUNCH),
            0,
            kind = 3,
            name = "😀".repeat(MealLimits.MOST_NAME),
            day = MealDays.RANGE.last,
            minuteOfDay = 1_439,
            note = "😀".repeat(MealLimits.MOST_NOTE),
            photoChanges = Int.MAX_VALUE,
        )
        val largest = PhotoEntity(fieldsOf(PHOTO), 0, LUNCH, position = 3, size = MealLimits.MOST_PHOTO_BYTES, wrappedKey = KEY + ByteArray(1_024 - KEY.size))

        assertEquals("400 and 2,000 bytes", 15 + 400 + 2_000, MealsBackupCodec.encode(longest).content.size)
        assertEquals(longest, MealsBackupCodec.decodeMeal(MealsBackupCodec.encode(longest)))
        assertEquals(largest, MealsBackupCodec.decodePhoto(MealsBackupCodec.encode(largest)))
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
    fun aBackupComesBackOnAnotherPhoneWithEveryMealAndPhotoByteForByte() {
        val (first, second) = twoPhones()
        val lunch = first.meal("Khachapuri", jpeg(640, 480), jpeg(300, 200, android.graphics.Color.BLUE), note = "With an egg")
        val soup = first.meal("Soup", day = DEC_16.minusDays(1))
        val large = first.mealWithBlankPhotos("Feast", 3 * 1_048_560L)

        assertEquals(BackupStep.Written(count = 3, files = 3, leftOut = 0), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))

        assertEquals(mealsOf(first), mealsOf(second))
        assertEquals(photosOf(first), photosOf(second))
        first.photosOf(lunch).zip(second.photosOf(lunch)).forEach { (here, there) ->
            assertEquals(FileState.READY, second.stateOf(there))
            assertArrayEquals(first.read(here), second.read(there))
        }
        val feast = second.photosOf(large).single()
        assertArrayEquals("a stream of several segments comes byte for byte", first.store.stream(feast.record.id).readBytes(), second.store.stream(feast.record.id).readBytes())
        assertEquals("Soup", second.meals().single { it.record.id == soup }.name)
        val before = second.meals() to second.photos()
        assertEquals("restoring twice changes nothing", BackupStep.Restored, restore(second))
        assertEquals(before, second.meals() to second.photos())
    }

    @Test
    fun aBackupOfMoreRecordsThanAreReadAtATimeHoldsEveryOneAndComesBackWhole() {
        val (first, second) = twoPhones()
        val many = MealLimits.MEALS_AT_A_TIME + 20
        runBlocking {
            repeat(many) { number ->
                first.repository.addMeal(NewMeal(MealKind.SNACK, "Meal $number", DayTime(DEC_16, number % 1_440), "", emptyList()))
            }
        }
        // Photo records whose streams are not on this phone: a backup lists them and leaves their streams out.
        val full = first.mealWithBlankPhotos("Full")
        runBlocking {
            repeat(MealLimits.PHOTOS_AT_A_TIME / MealLimits.MOST_PHOTOS_PER_MEAL + 5) {
                val blank = List(MealLimits.MOST_PHOTOS_PER_MEAL) {
                    val id = first.repository.reserveFileId()
                    NewFile(id, 1_000, Phone.WRAPPED_KEY).also(first.repository::keepNewFile)
                }
                first.repository.addMeal(NewMeal(MealKind.LUNCH, "With photos", DayTime(DEC_16, FIVE_PAST_ONE), "", blank))
            }
        }
        val photos = first.photos().size
        assertTrue(photos > MealLimits.PHOTOS_AT_A_TIME)

        assertEquals(BackupStep.Written(count = many + 1L + 130, files = 0, leftOut = photos.toLong()), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))

        assertEquals(mealsOf(first), mealsOf(second))
        assertEquals(photosOf(first), photosOf(second))
        assertTrue(second.meals().any { it.record.id == full })
    }

    @Test
    fun aPhotoThatIsNotOnThePhoneOrIsDamagedIsLeftOutAndItsRecordGoesIn() {
        val (first, second) = twoPhones()
        val lunch = first.meal("Lunch", jpeg(), jpeg(320, 240), jpeg(200, 100))
        val (gone, cut, whole) = first.photosOf(lunch)
        first.store.stream(gone.record.id).delete()
        RandomAccessFile(first.store.stream(cut.record.id), "rw").use { it.setLength(it.length() - 1) }

        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 2), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))

        val restored = second.photosOf(lunch).associateBy { it.record.id }
        assertEquals(setOf(gone.record.id, cut.record.id, whole.record.id), restored.keys)
        assertEquals(FileState.NOT_ON_PHONE, second.stateOf(restored.getValue(gone.record.id)))
        assertEquals(FileState.NOT_ON_PHONE, second.stateOf(restored.getValue(cut.record.id)))
        assertArrayEquals(first.read(whole), second.read(restored.getValue(whole.record.id)))
    }

    @Test
    fun theNewPhotosOfAnOpenFormAreNotInABackup() {
        val (first, second) = twoPhones()
        val lunch = first.meal("Lunch", jpeg())
        // A photo made in the form and not saved yet: its stream is stored, its record is not.
        val waiting = first.newPhoto()

        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 0), backUp(first))
        assertTrue("the backup leaves its stream alone", first.store.isWhole(waiting.id, waiting.size))
        assertEquals(BackupStep.Restored, restore(second))

        assertEquals(listOf(first.photosOf(lunch).single().record.id), second.photos().map { it.record.id })
        assertFalse(second.store.has(waiting.id))
    }

    @Test
    fun textsThatAnOlderVersionStoredOutsideTheLimitsAreRepairedBeforeABackupSoItCanBeUsed() {
        val (first, second) = twoPhones()
        val soup = first.meal("Soup", jpeg(), note = "With bread")
        val tea = first.meal("Tea", note = "Green")
        // What SQLite made of "U+FEFF Soup" and of "U+FEFF", a line break and "With bread".
        olderTexts(first, soup, name = " Soup", note = "\nWith bread")
        val before = first.meals().associateBy { it.record.id }

        assertEquals(BackupStep.Written(count = 2, files = 1, leftOut = 0), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))

        val after = first.meals().associateBy { it.record.id }
        val repaired = after.getValue(soup)
        assertEquals("the edit time stays, so a later edit elsewhere wins", before.getValue(soup).copy(name = "Soup", note = "With bread"),
            repaired.copy(changeNumber = before.getValue(soup).changeNumber))
        assertTrue("a new change number, so sync sends it", repaired.changeNumber > before.values.maxOf { it.changeNumber })
        assertEquals("a meal within the limits is left alone", before.getValue(tea), after.getValue(tea))
        assertEquals(mealsOf(first), mealsOf(second))
        assertEquals(photosOf(first), photosOf(second))
    }

    @Test
    fun everyTextThatAnOlderVersionCouldStoreIsWithinTheLimitsAfterTheSweep() {
        val phone = phone()
        val typed = OlderTexts.typed(200)
        val names = typed.map(MealText::savedName).filter(MealRules::isName)
        val notes = typed.map(MealText::savedNote).filter(MealRules::isNote)
        OlderTexts.stored(names).forEach { olderTexts(phone, phone.meal("Soup"), name = it, note = "") }
        OlderTexts.stored(notes).forEach { olderTexts(phone, phone.meal("Soup"), name = "", note = it) }
        val broken = phone.meals().count { !MealRules.isStored(it) }
        assertTrue("$broken are outside the limits", broken > (names.size + notes.size) / 8)
        var pokes = 0
        val poking = MealsRepository(phone.database, phone.clock, IdSource.RandomUuid, phone.store, checkpoint = { true }, changed = { pokes++ })

        runBlocking { poking.sweep(NoUndo) }

        assertEquals("the Sync app is poked once, so the repaired texts go out", 1, pokes)
        assertEquals(emptyList<String>(), phone.meals().filterNot(MealRules::isStored).map { it.name + it.note })
        runBlocking { poking.sweep(NoUndo) }
        assertEquals("nothing is left to repair", 1, pokes)
    }

    @Test
    fun textsThatStartWithAnInvisibleCharacterAreStoredAsTypedAndTheirBackupCanBeUsed() {
        val (first, second) = twoPhones()
        val texts = listOf("\uFEFF Soup", "\uFEFF", "\uFFFE Soup")
        texts.forEach { first.meal(it, note = it) }

        assertEquals(texts.map { it to it }.toSet(), first.meals().map { it.name to it.note }.toSet())
        assertEquals(BackupStep.Written(count = 3, files = 0, leftOut = 0), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))
        assertEquals(mealsOf(first), mealsOf(second))
    }

    @Test
    fun aMealOfABackupThatAnOlderVersionMadeWithSuchTextsIsTakenWithTheTextsCleaned() {
        val meal = MealEntity(fieldsOf(LUNCH), 0, kind = 1, name = " Soup", day = 20_803, minuteOfDay = 785, note = "\nWith bread\u00A0", photoChanges = 2)
        val record = MealsBackupCodec.encode(meal)

        assertEquals(meal.copy(name = "Soup", note = "With bread"), MealsBackupChecks(MealsBackupContent.DATA_VERSION).take(record))

        assertThrows("sync refuses it", UnreadableBackupException::class.java) { MealsBackupCodec.decodeMeal(record) }
        val broken = MealsBackupCodec.encode(meal.copy(name = " So\nup"))
        assertThrows("nothing else is cleaned", UnreadableBackupException::class.java) { MealsBackupChecks(MealsBackupContent.DATA_VERSION).take(broken) }
    }

    private fun olderTexts(phone: MealsPhone, id: String, name: String, note: String) = runBlocking {
        phone.database.useWriterConnection {
            it.executeSQL("UPDATE meal SET name = ${OlderTexts.sql(name)}, note = ${OlderTexts.sql(note)} WHERE id = '$id'")
        }
    }

    @Test
    fun theDeletedRecordsAreWipedBeforeABackupSoItHoldsNoDeletedContent() {
        val (first, second) = twoPhones()
        val lunch = first.meal("Lunch", jpeg(), note = "An egg")
        val photo = first.photosOf(lunch).single()
        // Deleted, and the phone stopped before its Undo ended: nothing is wiped yet.
        runBlocking { first.repository.deleteMeal(lunch) }

        assertEquals(BackupStep.Written(count = 0, files = 0, leftOut = 0), backUp(first))
        assertFalse("the stream went with the wipe", first.store.has(photo.record.id))
        assertEquals(BackupStep.Restored, restore(second))

        val meal = second.meals().single()
        val wiped = second.photos().single()
        assertTrue(meal.record.isDeleted && MealRules.isWiped(meal))
        assertTrue(wiped.record.isDeleted && MealRules.isWiped(wiped))
    }

    /** A backup of [phone] stops because of a deleted record that is not wiped, before it was given anything. */
    private fun assertNothingIsListed(phone: MealsPhone) {
        val content = MealsBackupContent(phone.database, phone.repository, clock, IdSource.RandomUuid, phone.services.filesLook)
        val sink = object : BackupSink by NoSink {
            override suspend fun record(record: BackupRecord) = error("a record was listed")
        }
        assertThrows(NotWipedException::class.java) { runBlocking { content.list(sink) } }
    }

    @Test
    fun aBackupStopsWhenADeletedRecordStillHoldsItsContent() {
        // A meal without a photo, and a photo whose meal stays, each alone: each stops the listing until the sweep wipes it.
        val phone = phone().also { it.giveKeys() }
        val soup = phone.meal("Soup")
        runBlocking { phone.repository.deleteMeal(soup) }
        assertNothingIsListed(phone)
        assertTrue(runBlocking { phone.repository.sweep(phone.services.snackbars) })

        val photo = phone.photosOf(phone.meal("Lunch", jpeg())).single()
        runBlocking { RecordWriter(phone.database, phone.database.photos(), clock, IdSource.RandomUuid).markDeleted(photo.record.id) }
        assertNothingIsListed(phone)
    }

    /** The look for what is not wiped is in the read that gives the records. An earlier look would miss this deletion. */
    @Test
    fun aRecordDeletedRightBeforeTheRecordsAreReadStopsTheBackup() {
        listOf("meal", "photo").forEach { type ->
            val driver = BeforeATransaction()
            val phone = MealsPhone(temporary.newFolder(), clock, database = memoryDatabase(driver)).also { phones += it }
            phone.giveKeys()
            phone.meal("Lunch", jpeg())

            driver.next = { it.execSQL("UPDATE $type SET deletedAt = updatedAt") }
            assertNothingIsListed(phone)

            assertNull("the deletion came", driver.next)
        }
    }

    /** Only the lock of the streams keeps a photo here that is deleted and wiped after the records were read. */
    @Test
    fun noStreamCanGoFromTheFirstRecordOfABackupToItsLastPhoto() {
        val phone = phone().also { it.giveKeys() }
        phone.meal("Lunch", jpeg(), jpeg())
        val content = MealsBackupContent(phone.database, phone.repository, clock, IdSource.RandomUuid, phone.services.filesLook)
        val given = mutableListOf<String>()
        fun give(what: String) {
            assertTrue("The streams are held at: $what", phone.repository.streams.isLocked)
            given += what
        }
        val sink = object : BackupSink {
            override suspend fun record(record: BackupRecord) = give("record")

            override suspend fun file(id: String, length: Long, content: InputStream) = give("file")

            override fun filesLeftOut(count: Long) = give("files left out")
        }

        runBlocking { content.list(sink) }

        assertEquals(listOf("record", "record", "record", "files left out", "file", "file"), given)
        assertFalse("They are free again", phone.repository.streams.isLocked)
    }

    @Test
    fun aBackupStopsWhenTheFolderOfTheStreamsCannotBeListed() {
        val phone = phone().also { it.giveKeys() }
        phone.meal("Lunch")
        // Something that cannot be listed stands where the folder of the streams goes: the sweep cannot tell what is in it.
        phone.store.folder.deleteRecursively()
        phone.store.folder.writeBytes(ByteArray(1))
        val left = File(phone.services.camera.folder, "left.jpg").apply { parentFile?.mkdirs() }
        left.writeBytes(ByteArray(1))

        assertEquals(BackupStep.NotWiped, backUp(phone))
        assertFalse("no backup is written", TestDocuments.file(DOCUMENT_NAME).exists())
        assertFalse("what the camera left goes all the same", left.exists())
    }

    @Test
    fun aPhotoWhoseMealIsNotOnThisPhoneIsLeftOutWithItsStream() {
        val (first, second) = twoPhones()
        first.meal("Lunch")
        // As sync could bring it: a photo before its meal, with its stream.
        val stream = ByteArray(StreamLength.of(2_400).toInt())
        val stray = PhotoEntity(fieldsOf(PHOTO), 0, LUNCH, position = 0, size = 2_400, wrappedKey = Phone.WRAPPED_KEY)
        runBlocking { RecordWriter(first.database, first.database.photos(), clock, IdSource.RandomUuid).takeFromBackup(stray) }
        first.store.folder.mkdirs()
        first.store.stream(PHOTO).writeBytes(stream)

        assertEquals(BackupStep.Written(count = 1, files = 0, leftOut = 0), backUp(first))
        assertEquals(BackupStep.Restored, restore(second))

        assertTrue(second.photos().isEmpty())
        assertFalse(second.store.has(PHOTO))
    }

    @Test
    fun theCheckAndARestoreRefuseABackupWhoseRecordsAndPhotosDoNotFitAndNothingChanges() {
        val phone = phone().also { it.giveKeys() }
        val kept = phone.meal("Kept")
        val stream = ByteArray(StreamLength.of(2_400).toInt())
        val lunch = mealRecord(LUNCH)
        val photo = photoRecord(PHOTO, LUNCH, size = 2_400)
        val cases = mapOf(
            "a meal ID that is there twice" to handMade(listOf(lunch, lunch)),
            "a photo ID that is there twice" to handMade(listOf(lunch, photo, photo)),
            "a photo whose meal is not in the backup" to handMade(listOf(photo)),
            "a record ID that is not version 4" to handMade(listOf(mealRecord("7c9e6679-7425-10de-944b-e07fc1f90ae7"))),
            // A photo's ID names its stream on the phone: only the form of a version 4 UUID is taken.
            "a photo ID that is not version 4" to handMade(listOf(lunch, photoRecord("0f1e2d3c-4b5a-1978-8695-a4b3c2d1e0ff", LUNCH, size = 2_400))),
            "another record type" to handMade(listOf(lunch, BackupRecord("note", fieldsOf(PHOTO), ByteArray(4)))),
            "a file entry with no photo record" to handMade(listOf(lunch), listOf(PHOTO to stream)),
            "a file entry that is there twice" to handMade(listOf(lunch, photo), listOf(PHOTO to stream, PHOTO to stream)),
            "a file entry of another length" to handMade(listOf(lunch, photo), listOf(PHOTO to stream + 0)),
            // With its meal, so that only the wiped photo can be what is refused.
            "a file entry of a wiped photo" to handMade(
                listOf(lunch, BackupRecord("photo", fieldsOf(PHOTO, deletedAt = NOW), wipedPhotoContent(LUNCH))),
                listOf(PHOTO to ByteArray(StreamLength.of(0).toInt())),
            ),
            "another data version" to handMade(listOf(lunch), dataVersion = 2),
        )
        val before = phone.meals() to phone.photos()

        cases.forEach { (why, content) ->
            val written = writeBackup(phone.keys.crypto, MealsServices.APP_NAME, content, clock, document)
            val looked = runBlocking { phone.services.backups.look(document) {} }
            if (content.dataVersion == MealsBackupContent.DATA_VERSION) {
                assertEquals("$why: the check refuses it, before the question", BackupStep.Unreadable, looked)
                assertEquals("$why: a restore refuses it too", BackupStep.Unreadable, restoreWithoutTheCheck(phone, written))
            } else {
                assertEquals("$why: a newer version made it", BackupStep.Refused(BackupAnswer.NewerVersion), looked)
            }
            assertEquals("$why: nothing changes", before, phone.meals() to phone.photos())
            assertFalse("$why: no stream moves in", phone.store.has(PHOTO))
        }
        assertEquals("Kept", phone.meals().single { it.record.id == kept }.name)
    }

    @Test
    fun aRestoreBringsMorePhotosThanAnAddWouldLetAMealHold() {
        val phone = phone().also { it.giveKeys() }
        // 5 photos of one meal, each with its stream: a count stops only adding a photo, never a restore.
        val ids = List(MealLimits.MOST_PHOTOS_PER_MEAL + 1) { "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0%02x".format(it) }
        val stream = ByteArray(StreamLength.of(2_400).toInt())
        writeBackup(
            phone.keys.crypto,
            MealsServices.APP_NAME,
            handMade(listOf(mealRecord(LUNCH)) + ids.map { photoRecord(it, LUNCH, size = 2_400) }, ids.map { it to stream }),
            clock,
            document,
        )

        assertEquals(BackupStep.Restored, restore(phone))

        assertEquals(MealLimits.MOST_PHOTOS_PER_MEAL + 1, phone.photosOf(LUNCH).size)
        assertTrue("Each stream moved in", ids.all { phone.store.isWhole(it, 2_400) })
    }

    @Test
    fun afterARestoreAPhotoOlderThanItsDeletedMealGoesWithTheMealsTimeAndOneAsNewAsTheDeletionStays() {
        val phone = phone().also { it.giveKeys() }
        val deletedAt = backUpAMealDeletedAfterAPhotoWasAdded(phone)

        assertEquals(BackupStep.Restored, restore(phone))

        val photos = phone.photos().associateBy { it.record.id }
        val older = photos.getValue(PHOTO)
        assertEquals("the meal's time, not the clock's", RecordFields(PHOTO, NOW, deletedAt, deletedAt), older.record)
        assertTrue(MealRules.isWiped(older))
        assertFalse(phone.store.has(PHOTO))
        val asNew = photos.getValue(SECOND_PHOTO)
        assertFalse("written with the meal's time, it would lose the tie in sync: it stays as it came", asNew.record.isDeleted)
        assertTrue(phone.store.has(SECOND_PHOTO))
        assertTrue("its meal is deleted, so it shows nowhere", MealRules.isWiped(phone.meals().single()))
    }

    /**
     * Writes, with the keys of [phone], a backup of another copy of Meals
     * that deleted the meal LUNCH after its photo PHOTO was added. Its
     * photo SECOND_PHOTO has the very time of the deletion. Returns that
     * time.
     */
    private fun backUpAMealDeletedAfterAPhotoWasAdded(phone: MealsPhone): Long {
        val stream = ByteArray(StreamLength.of(2_400).toInt())
        val deletedAt = NOW + 2
        writeBackup(
            phone.keys.crypto,
            MealsServices.APP_NAME,
            handMade(
                listOf(
                    BackupRecord("meal", fieldsOf(LUNCH, later = 2, deletedAt = deletedAt), mealContent()),
                    photoRecord(PHOTO, LUNCH, size = 2_400),
                    BackupRecord("photo", RecordFields(SECOND_PHOTO, NOW, deletedAt, null), photoContent(size = 2_400, position = 1)),
                ),
                listOf(PHOTO to stream, SECOND_PHOTO to stream),
            ),
            clock,
            document,
        )
        return deletedAt
    }

    @Test
    fun aPhotoThatCannotMoveInButGoesWithItsDeletedMealEndsAsAnyRestore() {
        val phone = phone().also { it.giveKeys() }
        val deletedAt = backUpAMealDeletedAfterAPhotoWasAdded(phone)
        // The photo's rename fails. The sweep then deletes it with its meal, so a second restore would bring nothing.
        val inTheWay = phone.store.stream(PHOTO).apply { mkdirs() }
        File(inTheWay, "other").writeBytes(ByteArray(1))

        assertEquals(BackupStep.Restored, restore(phone))

        val older = phone.photos().single { it.record.id == PHOTO }
        assertEquals(RecordFields(PHOTO, NOW, deletedAt, deletedAt), older.record)
        assertTrue(MealRules.isWiped(older))
        assertTrue("the other photo moved in", phone.store.isWhole(SECOND_PHOTO, 2_400))
    }

    @Test
    fun aRestoreThatCannotReadItsPhotosAfterTheSweepStillSaysSomeAreLeft() {
        val (first, second) = twoPhones()
        val lunch = first.meal("Lunch", jpeg())
        val photo = first.photosOf(lunch).single()
        backUp(first)
        val inTheWay = second.store.stream(photo.record.id).apply { mkdirs() }
        File(inTheWay, "other").writeBytes(ByteArray(1))
        // The streams are held, so the restore waits after its transaction, before the moves.
        runBlocking { second.repository.streams.lock() }
        val ending = CompletableFuture.supplyAsync { restore(second) }
        eventually { second.meals().isNotEmpty() }
        // From now on the photos cannot be read: not by the sweep, and not when the restore asks which are still there.
        second.database.refuseReadsOf("photo")
        second.repository.streams.unlock()

        // Not "Nothing in Meals has changed": the meals are restored.
        assertEquals(BackupStep.RestoredFilesLeft, ending.get(10, TimeUnit.SECONDS))
        assertEquals(listOf("Lunch"), second.meals().map { it.name })
    }

    @Test
    fun aStreamMovesInOnlyForAPhotoThatIsNotDeletedAndHasNoWholeStream() {
        val (first, second) = twoPhones()
        val lunch = first.meal("Lunch", jpeg(), jpeg(320, 240), jpeg(200, 100))
        val (gone, cut, removed) = first.photosOf(lunch)
        backUp(first)
        restore(second)
        // On the second phone: one stream gone, one cut, and one photo removed in the form and wiped, a newer edit than the backup's.
        second.store.stream(gone.record.id).delete()
        RandomAccessFile(second.store.stream(cut.record.id), "rw").use { it.setLength(10) }
        later()
        assertEquals(Saved.WRITTEN, runBlocking { second.repository.saveMeal(lunch, MealChanges(removedPhotoIds = setOf(removed.record.id))) })

        assertEquals(BackupStep.Restored, restore(second))

        val photos = second.photos().associateBy { it.record.id }
        assertArrayEquals("the same record, with no stream: it moves in", first.read(gone), second.read(photos.getValue(gone.record.id)))
        assertArrayEquals("a stream of another length is replaced", first.read(cut), second.read(photos.getValue(cut.record.id)))
        val wiped = photos.getValue(removed.record.id)
        assertTrue("the newer removal stays", wiped.record.isDeleted && MealRules.isWiped(wiped))
        assertFalse("its stream does not come back", second.store.has(removed.record.id))
    }

    /**
     * **Undo** makes a photo's record newer than the one in the backup,
     * but the photo keeps its key and its bytes: the stream of the backup
     * is still its stream.
     */
    @Test
    fun aMissingPhotoOfAMealThatWasDeletedAndBroughtBackComesBackFromABackup() {
        val phone = phone()
        phone.giveKeys()
        val lunch = phone.meal("Lunch", jpeg(), jpeg(320, 240), jpeg(200, 100))
        val (gone, cut, kept) = phone.photosOf(lunch)
        val bytes = listOf(gone, cut).associate { it.record.id to phone.read(it) }
        backUp(phone)
        // One stream is gone and one is cut. The third is whole, with other bytes than the backup's, to show that it stays.
        phone.store.stream(gone.record.id).delete()
        RandomAccessFile(phone.store.stream(cut.record.id), "rw").use { it.setLength(10) }
        val whole = ByteArray(StreamLength.of(kept.size).toInt()) { 7 }
        phone.store.stream(kept.record.id).writeBytes(whole)
        later()
        runBlocking { assertTrue(phone.repository.undo(checkNotNull(phone.repository.deleteMeal(lunch)))) }
        val before = phone.meals() to phone.photos()
        assertTrue("Undo made every record newer", phone.photos().all { it.record.updatedAt > kept.record.updatedAt })
        assertEquals(FileState.NOT_ON_PHONE, phone.stateOf(gone))

        assertEquals(BackupStep.Restored, restore(phone))

        assertEquals("the newer records stay as they are", before, phone.meals() to phone.photos())
        val photos = phone.photos().associateBy { it.record.id }
        assertArrayEquals("the missing stream moves in", bytes.getValue(gone.record.id), phone.read(photos.getValue(gone.record.id)))
        assertArrayEquals("a stream of another length is replaced", bytes.getValue(cut.record.id), phone.read(photos.getValue(cut.record.id)))
        assertArrayEquals("a whole stream is not", whole, phone.store.stream(kept.record.id).readBytes())
    }

    @Test
    fun aMissingPhotoThatWasBroughtBackAndCannotMoveInIsNamedInTheEnding() {
        val phone = phone()
        phone.giveKeys()
        val lunch = phone.meal("Lunch", jpeg())
        val photo = phone.photosOf(lunch).single()
        val bytes = phone.read(photo)
        backUp(phone)
        later()
        runBlocking { assertTrue(phone.repository.undo(checkNotNull(phone.repository.deleteMeal(lunch)))) }
        // A folder that is not empty stands where the stream goes, so its rename fails.
        val inTheWay = phone.store.stream(photo.record.id).apply {
            delete()
            mkdirs()
        }
        File(inTheWay, "other").writeBytes(ByteArray(1))

        assertEquals(BackupStep.RestoredFilesLeft, restore(phone))

        inTheWay.deleteRecursively()
        assertEquals("restoring the same backup again brings it", BackupStep.Restored, restore(phone))
        assertArrayEquals(bytes, phone.read(phone.photosOf(lunch).single()))
    }

    /** A photo's `id` has one content for good, so no Meals writes such a backup. If one comes, its stream is not the photo's. */
    @Test
    fun aStreamThatIsNotAsLongAsTheStoredRecordSaysDoesNotMoveIn() {
        val phone = phone()
        phone.giveKeys()
        val newer = BackupRecord("photo", RecordFields(PHOTO, NOW, NOW + 2, null), photoContent(size = 700))
        writeBackup(phone.keys.crypto, MealsServices.APP_NAME, handMade(listOf(mealRecord(LUNCH), newer)), clock, document)
        assertEquals(BackupStep.Restored, restore(phone))
        val stream = ByteArray(StreamLength.of(2_400).toInt())
        val older = handMade(listOf(mealRecord(LUNCH), photoRecord(PHOTO, LUNCH, size = 2_400)), listOf(PHOTO to stream))
        writeBackup(phone.keys.crypto, MealsServices.APP_NAME, older, clock, document)

        assertEquals(BackupStep.Restored, restore(phone))

        assertEquals("the newer record stays", 700L, phone.photos().single().size)
        assertFalse(phone.store.has(PHOTO))
    }

    @Test
    fun aPhotoThatAReadFoundDamagedIsReadyOnceARestoreBringsItsWholeStream() {
        val phone = phone()
        phone.giveKeys()
        val lunch = phone.meal("Lunch", jpeg())
        val photo = phone.photosOf(lunch).single()
        val bytes = phone.read(photo)
        backUp(phone)
        RandomAccessFile(phone.store.stream(photo.record.id), "rw").use { it.setLength(it.length() - 1) }
        // A row's image meets the damage, and the reader remembers it while Meals runs.
        assertNull(runBlocking { phone.services.images.decode(photo.record.id, photo.size, 100) })
        assertEquals(FileState.DAMAGED, phone.stateOf(photo))

        assertEquals(BackupStep.Restored, restore(phone))

        assertEquals("the stream that moved in is whole", FileState.READY, phone.stateOf(photo))
        assertArrayEquals(bytes, phone.read(photo))
    }

    @Test
    fun aStreamThatLandsWhileItsMoveThrowsAfterwardsAlsoEndsTheDamageAReadFound() {
        val phone = phone()
        phone.giveKeys()
        val lunch = phone.meal("Lunch", jpeg())
        val photo = phone.photosOf(lunch).single()
        val bytes = phone.read(photo)
        val whole = temporary.newFile().also { phone.store.stream(photo.record.id).copyTo(it, overwrite = true) }
        RandomAccessFile(phone.store.stream(photo.record.id), "rw").use { it.setLength(it.length() - 1) }
        assertNull(runBlocking { phone.services.images.decode(photo.record.id, photo.size, 100) })
        val records = listOf(MealsBackupCodec.encode(phone.meals().single()), MealsBackupCodec.encode(phone.photos().single()))
        // The rename lands, and then what follows it throws, as a flush of the folder that fails.
        val file = object : CheckedFile {
            override val id = photo.record.id
            override val length = whole.length()

            override fun open(): InputStream = whole.inputStream()

            override fun moveTo(target: File) {
                check(whole.renameTo(target))
                throw IOException("The folder could not be flushed")
            }
        }
        val backup = object : CheckedBackup {
            override val dataVersion = MealsBackupContent.DATA_VERSION
            override val madeAt = phone.clock.nowMillis()
            override val recordCount = records.size.toLong()
            override val fileCount = 1L

            override suspend fun forEachRecord(action: suspend (BackupRecord) -> Unit) = records.forEach { action(it) }

            override suspend fun forEachFile(action: suspend (CheckedFile) -> Unit) = action(file)
        }
        val content = MealsBackupContent(phone.database, phone.repository, phone.clock, IdSource.RandomUuid, phone.services.filesLook)

        runBlocking { content.restore(backup) }

        assertEquals("the stream is whole, so it moved in", FileState.READY, phone.stateOf(photo))
        assertArrayEquals(bytes, phone.read(photo))
    }

    @Test
    fun aPhotoThatCannotMoveInIsNamedInTheEndingAndRestoringAgainBringsIt() {
        val (first, second) = twoPhones()
        val lunch = first.meal("Lunch", jpeg(), jpeg(320, 240))
        val (blocked, other) = first.photosOf(lunch)
        backUp(first)
        // A folder that is not empty stands where the photo's stream goes on the second phone, so its rename fails.
        val inTheWay = second.store.stream(blocked.record.id).apply { mkdirs() }
        File(inTheWay, "other").writeBytes(ByteArray(1))

        assertEquals(BackupStep.RestoredFilesLeft, restore(second))

        assertEquals(listOf("Lunch"), second.meals().map { it.name })
        val photos = second.photos().associateBy { it.record.id }
        assertEquals(FileState.NOT_ON_PHONE, second.stateOf(photos.getValue(blocked.record.id)))
        assertArrayEquals("the other photo moved in", first.read(other), second.read(photos.getValue(other.record.id)))

        inTheWay.deleteRecursively()
        assertEquals("restoring the same backup again brings it", BackupStep.Restored, restore(second))
        assertArrayEquals(first.read(blocked), second.read(second.photos().single { it.record.id == blocked.record.id }))
    }

    @Test
    fun aRestoreWhoseListOfPhotosCannotBeReadKeepsItsRecordsSweepsAndSaysSo() {
        val (first, second) = twoPhones()
        first.meal("Lunch", jpeg())
        backUp(first)
        // A stream that no record names: the sweep after a restore removes it.
        val stray = second.store.stream(UUID.randomUUID().toString()).apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(10))
        }
        // The streams are held, so the restore waits after its transaction, before the moves.
        runBlocking { second.repository.streams.lock() }
        val ending = CompletableFuture.supplyAsync { restore(second) }
        eventually { second.meals().isNotEmpty() }
        // Now the list of the staged streams can no longer be read.
        second.stagingFolder.listFiles().orEmpty().forEach { it.deleteRecursively() }
        second.repository.streams.unlock()

        assertEquals(BackupStep.RestoredFilesLeft, ending.get(10, TimeUnit.SECONDS))
        assertEquals(listOf("Lunch"), second.meals().map { it.name })
        assertEquals(FileState.NOT_ON_PHONE, second.stateOf(second.photos().single()))
        assertFalse("the sweep ran", stray.exists())
    }

    @Test
    fun aWipedMealComesBackWithTheNewerEditOfAnotherCopyAndOnlyItsNewerPhotos() {
        val (first, second) = twoPhones()
        val lunch = first.meal("Lunch", jpeg(), note = "An egg")
        val old = first.photosOf(lunch).single()
        backUp(first)
        restore(second)
        later()
        // The second phone deletes the meal, and its Undo ends: the meal and its photo are wiped.
        runBlocking { second.repository.wipe(checkNotNull(second.repository.deleteMeal(lunch))) }
        later()
        // Later, the first phone edits the meal and adds a photo to it.
        val added = first.newPhoto(jpeg(320, 240))
        assertEquals(Saved.WRITTEN, runBlocking { first.repository.saveMeal(lunch, MealChanges(note = "Two eggs", newPhotos = listOf(added))) })
        backUp(first)

        assertEquals(BackupStep.Restored, restore(second))

        val meal = second.meals().single()
        assertFalse(meal.record.isDeleted)
        assertEquals("Two eggs", meal.note)
        val photos = second.photos().associateBy { it.record.id }
        assertArrayEquals("the newer photo comes back", first.read(first.photosOf(lunch).single { it.record.id == added.id }), second.read(photos.getValue(added.id)))
        val stays = photos.getValue(old.record.id)
        assertTrue("the photo the other copy did not touch stays deleted and wiped", stays.record.isDeleted && MealRules.isWiped(stays))
        assertNull(second.photosOf(lunch).singleOrNull { it.record.id == old.record.id })
    }

    @Test
    fun aBackupAndARestoreTellHowFarTheyHaveCome() {
        val (first, second) = twoPhones()
        first.mealWithBlankPhotos("Feast", 3 * 1_048_560L, 2_400)
        val writing = mutableListOf<BackupStep>()
        val restoring = mutableListOf<BackupStep>()

        val written = runBlocking { first.services.backups.write(document) { writing += it } }
        val question = runBlocking { second.services.backups.look(document) { restoring += it } } as BackupStep.Question
        val restored = runBlocking { second.services.backups.restore(document, question) { restoring += it } }

        assertEquals(BackupStep.Written(count = 1, files = 2, leftOut = 0), written)
        assertEquals(1L, question.count)
        assertEquals(2L, question.backup.files)
        assertEquals(BackupStep.Restored, restored)
        val percents = writing.filterIsInstance<BackupStep.Writing>().map { it.percent }
        assertEquals("writing starts at 0 once the photos are counted", listOf(null, 0), percents.take(2))
        assertEquals(100, percents.last())
        assertTrue("it only goes up", percents.filterNotNull().zipWithNext().all { (before, after) -> after >= before })
        assertEquals("then the check, up to 100", 100, writing.filterIsInstance<BackupStep.Checking>().last().percent)
        assertEquals(100, restoring.filterIsInstance<BackupStep.Checking>().last().percent)
        assertEquals(100, restoring.filterIsInstance<BackupStep.Restoring>().last().percent)
    }

    @Test
    fun theSuggestedNameIsOfMealsAndToday() {
        assertEquals("meals-2026-12-16.shkbackup", phone().services.backups.suggestedName())
    }

    @Test
    fun whatAStoppedRestoreLeftIsDeletedOffTheThreadThatStartsMeals() {
        val folder = temporary.newFolder()
        val leftover = File(folder, "no-backup/shk-restore/a-stopped-restore/file-0").apply {
            parentFile?.mkdirs()
            writeBytes(ByteArray(1_000))
        }
        val held = Held()
        val phone = MealsPhone(folder, clock, held.dispatcher).also { phones += it }

        phone.services.start()

        assertTrue("start() returns before anything is deleted, as on the main thread", leftover.exists())
        held.runUntil { !leftover.exists() }
    }

    @Test
    fun aBackupMovesTheKeysOfThePhotosMadeBeforeTheRecoveryKeyFirstSoAnotherPhoneOpensThem() {
        val first = phone()
        // A photo made before the recovery key: its key is sealed by a key of this phone only.
        val lunch = first.meal("Lunch", jpeg())
        val recoveryKey = first.giveKeys()
        val second = phone().also { it.giveKeys(recoveryKey) }
        assertTrue(first.keys.crypto.setup.fileKeyMoveIsPending())

        assertEquals(BackupStep.Written(count = 1, files = 1, leftOut = 0), backUp(first))

        assertFalse("the move ended before the backup", first.keys.crypto.setup.fileKeyMoveIsPending())
        assertEquals(BackupStep.Restored, restore(second))
        val restored = second.photosOf(lunch).single()
        assertEquals("the other phone opens it with the same recovery key", FileState.READY, second.stateOf(restored))
        assertArrayEquals(first.read(first.photosOf(lunch).single()), second.read(restored))
    }

    /** A sink that takes everything and keeps nothing. */
    private object NoSink : BackupSink {
        override suspend fun record(record: BackupRecord) = Unit

        override suspend fun file(id: String, length: Long, content: InputStream) = Unit

        override fun filesLeftOut(count: Long) = Unit
    }

    private companion object {
        const val LUNCH = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        const val PHOTO = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
        const val SECOND_PHOTO = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e100"

        /** The name of the document of the test's backups. */
        const val DOCUMENT_NAME = "meals-2026-12-16.shkbackup"

        /** A wrapped file key of 173 bytes, as `core/crypto` makes them, as in the spec's example. */
        val KEY: ByteArray = byteArrayOf(0x53, 0x48, 0x4B, 0x01, 0x04, 0x01) + ByteArray(167) { (it + 1).toByte() }

        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

        /** A meal's content with these values, the name and note as bytes, as a backup could hold them. */
        fun mealContent(
            kind: Int = 1,
            day: Int = 20_803,
            minute: Int = 785,
            photoChanges: Int = 0,
            name: ByteArray = "Soup".toByteArray(),
            note: ByteArray = ByteArray(0),
        ): ByteArray = ByteBuffer.allocate(15 + name.size + note.size)
            .put(kind.toByte()).putInt(day).putShort(minute.toShort()).putInt(photoChanges)
            .putShort(name.size.toShort()).put(name).putShort(note.size.toShort()).put(note)
            .array()

        /** A photo's content with these values as bytes, as a backup could hold them. */
        fun photoContent(size: Int = 2_400, position: Int = 0, key: ByteArray = KEY, mealId: String = LUNCH): ByteArray {
            val meal = UUID.fromString(mealId)
            return ByteBuffer.allocate(23 + key.size)
                .putLong(meal.mostSignificantBits).putLong(meal.leastSignificantBits)
                .put(position.toByte()).putInt(size).putShort(key.size.toShort()).put(key)
                .array()
        }

        /** The wiped form of a photo of the meal [mealId]. */
        fun wipedPhotoContent(mealId: String): ByteArray = photoContent(size = 0, key = ByteArray(0), mealId = mealId)

        fun mealRecord(id: String, deletedAt: Long? = null): BackupRecord = BackupRecord("meal", fieldsOf(id, deletedAt = deletedAt), mealContent())

        fun photoRecord(id: String, mealId: String, size: Int): BackupRecord =
            BackupRecord("photo", RecordFields(id, NOW, NOW + 1, null), photoContent(size = size, mealId = mealId))
    }
}
