package app.shkriuss.feature.repairs

import android.database.SQLException
import androidx.sqlite.execSQL
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.BackupSink
import app.shkriuss.core.backup.NotWipedException
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.testing.BeforeATransaction
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.otherRecord
import app.shkriuss.feature.repairs.data.EntryEntity
import app.shkriuss.feature.repairs.data.PhotoEntity
import app.shkriuss.feature.repairs.data.ThingEntity
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The bytes of the records in a backup, what a backup lists, and what a
 * restore takes and refuses (docs/apps/repairs/spec.md, "Backup contents").
 * The bytes here are those of the specification: a released Repairs must
 * read them for ever.
 */
@RunWith(RobolectricTestRunner::class)
class RepairsBackupContentTest {
    private val repairs = TestRepairs()
    private val database get() = repairs.database
    private val repository get() = repairs.repository
    private val content = repairs.backupContent()

    @After
    fun close() = repairs.close()

    private val car = ThingEntity(fieldsOf(CAR), 0, "Car")
    private val oilChange = EntryEntity(
        fieldsOf(ENTRY),
        0,
        thingId = CAR,
        kind = 1,
        title = "Oil change",
        day = 20_811,
        costMinor = 18_000,
        currency = "GEL",
        note = "5W-30",
        photoChanges = 1,
        nextDay = 21_176,
        nextMinute = 540,
    )
    private val photo = photoOf(PHOTO, ENTRY, size = 512_000)

    /** The example of the specification. */
    private val example = listOf(car, oilChange, photo)

    /** An entry with nothing that can be left out. */
    private val plain = oilChange.copy(thingId = OTHER, kind = 0, costMinor = null, currency = "", note = "", photoChanges = 0, nextDay = null, nextMinute = null)

    private fun encoded(vararg rows: Record<*>): List<BackupRecord> = rows.map(RepairsBackupCodec::encode)

    private fun BackupRecord.with(content: ByteArray) = BackupRecord(type, fields, content)

    private fun stream(size: Long = 3_000) = ByteArray(StreamLength.of(size).toInt())

    /** Checks and restores a backup, as Repairs does one after the other: what the check takes, the restore takes. */
    private fun restore(records: List<BackupRecord>, files: List<Pair<String, ByteArray>> = emptyList(), into: RepairsBackupContent = content) = runBlocking {
        check(records, files, into)
        into.restore(ListedBackup(records, files))
    }

    private fun check(records: List<BackupRecord>, files: List<Pair<String, ByteArray>>, by: RepairsBackupContent = content) =
        by.checker(RepairsBackupContent.DATA_VERSION).run {
            records.forEach(::record)
            files.forEach { (id, bytes) -> file(id, bytes.size.toLong()) }
            end()
        }

    /** The check and the restore each refuse this backup, and nothing changes, though a good record stands before the bad one. */
    private fun assertRefused(what: String, records: List<BackupRecord>, files: List<Pair<String, ByteArray>> = emptyList()) {
        val all = encoded(ThingEntity(fieldsOf(TestIdSource.idNumber(999)), 0, "Good")) + records
        val before = database.everything()
        assertThrows("The check took $what", UnreadableBackupException::class.java) { check(all, files) }
        assertThrows("The restore took $what", UnreadableBackupException::class.java) { runBlocking { content.restore(ListedBackup(all, files)) } }
        assertEquals("Something changed after $what", before, database.everything())
        assertEquals("A stream moved in after $what", emptySet<String>(), repairs.streams())
    }

    // The bytes.

    @Test
    fun theExampleOfTheSpecificationIsItsBytes() {
        val bytes = listOf(
            "0003 436172",
            "6f1c2b3a4d5e4f608a7b9c0d1e2f3a4b 01 0000514b 0000000000004650 47454c 00000001 000052b8 0000021c " +
                "000a 4f696c206368616e6765 0005 35572d3330",
            "7c9e6679742540de944be07fc1f90ae7 00 0007d000 00ad " + SOME_KEY.toHex(),
        )
        val types = listOf("thing", "entry", "photo")

        assertEquals(bytes.map { it.replace(" ", "") }, example.map { RepairsBackupCodec.encode(it).content.toHex() })
        assertEquals(types, example.map { RepairsBackupCodec.encode(it).type })
        assertEquals(example.map { it.record }, example.map { RepairsBackupCodec.encode(it).fields })
        assertEquals("the cost, the day and the title", listOf(2 + 3, 48 + 10 + 5, 23 + 173), bytes.map { it.fromHex().size })
        // The other way, from the bytes of the specification and not from what this app wrote.
        val read = example.indices.map { RepairsBackupCodec.decode(BackupRecord(types[it], example[it].record, bytes[it].fromHex())) }
        assertEquals(example, read)
    }

    @Test
    fun theWipedFormsAreThoseOfTheSpecification() {
        val wiped = listOf(RepairsRules.wiped(car.changed(deleted = true)), RepairsRules.wiped(oilChange.changed(deleted = true)), RepairsRules.wiped(photo.changed(deleted = true)))
        val bytes = listOf(
            "0000",
            "00000000000000000000000000000000 00 00000000 ffffffffffffffff 000000 00000000 ffffffff ffffffff 0000 0000",
            "7c9e6679742540de944be07fc1f90ae7 00 00000000 0000",
        )

        assertEquals(bytes.map { it.replace(" ", "") }, encoded(*wiped.toTypedArray()).map { it.content.toHex() })
        assertEquals(wiped, encoded(*wiped.toTypedArray()).map(RepairsBackupCodec::decode))
    }

    @Test
    fun whatAnEntryDoesNotHaveIsZerosOrMinusOne() {
        val record = RepairsBackupCodec.encode(plain)
        val bytes = "00".repeat(16) + " 00 0000514b ffffffffffffffff 000000 00000000 ffffffff ffffffff 000a 4f696c206368616e6765 0000"
        assertEquals(bytes.replace(" ", ""), record.content.toHex())
        assertEquals(plain, RepairsBackupCodec.decode(record))
    }

    @Test
    fun theLongestTextsAndTheLargestNumbersGoBothWays() {
        // One bell is four bytes in UTF-8 and two in the memory of the app.
        val longest = listOf(
            car.copy(name = "🔔".repeat(60)),
            oilChange.copy(
                title = "🔔".repeat(100),
                note = "🔔".repeat(2_000),
                day = 2_932_896,
                costMinor = 999_999_999_999,
                photoChanges = Int.MAX_VALUE,
                nextDay = 2_932_896,
                nextMinute = 1_439,
            ),
            photo.copy(position = 7, size = 10_000_000, wrappedKey = SOME_KEY + ByteArray(1_024 - SOME_KEY.size)),
        )
        val records = encoded(*longest.toTypedArray())

        assertEquals(listOf(2 + 240, 48 + 400 + 8_000, 23 + 1_024), records.map { it.content.size })
        assertEquals("a length over 127 bytes", "00f0", records[0].content.copyOf(2).toHex())
        assertEquals(longest, records.map(RepairsBackupCodec::decode))
        val smallest = oilChange.copy(day = 0, costMinor = 1, nextDay = 0, nextMinute = 0)
        assertEquals(smallest, RepairsBackupCodec.decode(RepairsBackupCodec.encode(smallest)))
    }

    @Test
    fun aTextOfManyLinesAndScriptsKeepsEachCharacter() {
        val written = oilChange.copy(title = "ზეთის შეცვლა", note = "First line\n\n  third, \"quoted\" Ω≈ç√ 株式 👩‍💻")
        assertEquals(written, RepairsBackupCodec.decode(RepairsBackupCodec.encode(written)))
    }

    // What is refused.

    @Test
    fun aValueOutsideItsLimitsIsRefused() {
        val entry = RepairsBackupCodec.encode(oilChange)
        fun entryWith(at: Int, bytes: String) = entry.with(entry.content.copyOf().also { bytes.fromHex().copyInto(it, at) })
        val entries = mapOf(
            "a kind of 2" to entryWith(16, "02"),
            "a day before 1970" to entryWith(17, "ffffffff"),
            "a day after 9999" to entryWith(17, "002cc0a1"),
            "a cost of 0" to entryWith(21, "0000000000000000"),
            "a cost below -1" to entryWith(21, "fffffffffffffffe"),
            "a cost of a million millions" to entryWith(21, "000000e8d4a51000"),
            "no cost with a currency" to entryWith(21, "ffffffffffffffff"),
            "a cost with no currency" to entryWith(29, "000000"),
            "a currency that no table has" to entryWith(29, "585959"),
            "a currency of three spaces and no cost" to RepairsBackupCodec.encode(plain.copy(currency = "   ")),
            "a currency in small letters" to entryWith(29, "67656c"),
            "a currency with bytes past ASCII" to entryWith(29, "c7454c"),
            "a count of photos below 0" to entryWith(32, "ffffffff"),
            "a next day with no time" to entryWith(40, "ffffffff"),
            "a next time with no day" to entryWith(36, "ffffffff"),
            "a next day before -1" to entryWith(36, "fffffffe"),
            "a next day after 9999" to entryWith(36, "002cc0a1"),
            "a next time of 24:00" to entryWith(40, "000005a0"),
            "a thing whose ID is not version 4" to entryWith(6, "1f"),
            "a title that is not UTF-8" to entryWith(46, "c328"),
            "a title of two lines" to entryWith(48, "0a"),
            "a note that is not UTF-8" to entryWith(58, "c328"),
            "a note with a control character" to entryWith(59, "07"),
            "no title" to RepairsBackupCodec.encode(plain.copy(title = "")),
            "a title of 101 characters" to RepairsBackupCodec.encode(plain.copy(title = "a".repeat(101))),
            "a note of 2,001 characters" to RepairsBackupCodec.encode(plain.copy(note = "a".repeat(2_001))),
        )
        val stored = RepairsBackupCodec.encode(photo)
        val photos = mapOf(
            "an entry whose ID is not version 4" to stored.with(stored.content.copyOf().also { it[6] = 0x10 }),
            "no entry" to stored.with(ByteArray(16) + stored.content.drop(16)),
            "a ninth position" to RepairsBackupCodec.encode(photo.copy(position = 8)),
            "no bytes" to RepairsBackupCodec.encode(photo.copy(size = 0)),
            "bytes below 0" to stored.with(stored.content.copyOf().also { it[17] = -1 }),
            "more than 10,000,000 bytes" to RepairsBackupCodec.encode(photo.copy(size = 10_000_001)),
            "a key of another kind" to RepairsBackupCodec.encode(photo.copy(wrappedKey = SOME_KEY.copyOf().also { it[4] = 2 })),
            "a key of 49 bytes" to RepairsBackupCodec.encode(photo.copy(wrappedKey = SOME_KEY.copyOf(49))),
            "a key of 1,025 bytes" to RepairsBackupCodec.encode(photo.copy(wrappedKey = SOME_KEY + ByteArray(1_025 - SOME_KEY.size))),
        )
        val things = listOf("", "a".repeat(61), " Car", "Car ", "Ca\nr").associate { "the name \"$it\"" to RepairsBackupCodec.encode(car.copy(name = it)) } +
            ("a name that is not UTF-8" to BackupRecord("thing", car.record, "0002 c328".fromHex()))

        // On its own too: a photo with a wrong entry would else be refused because that entry is not in the backup.
        (entries + things + photos).forEach { (what, record) ->
            assertThrows("Took $what", UnreadableBackupException::class.java) { RepairsBackupCodec.decode(record) }
        }
        (entries + things).forEach { (what, record) -> assertRefused(what, listOf(record)) }
        photos.forEach { (what, record) -> assertRefused(what, encoded(oilChange) + record) }
    }

    @Test
    fun aContentOfAnotherLengthThanItsFieldsGiveIsRefused() {
        example.forEach { row ->
            val record = RepairsBackupCodec.encode(row)
            val cuts = record.content.indices.filter { it < 70 || it > record.content.size - 5 }.map { record.content.copyOf(it) }
            (cuts + (record.content + 0)).forEach { bytes ->
                assertThrows("${record.type} of ${bytes.size} bytes", UnreadableBackupException::class.java) { RepairsBackupCodec.decode(record.with(bytes)) }
            }
        }
        assertRefused("a thing with one byte more", encoded(car).map { it.with(it.content + 0) })
        assertRefused("a thing with one byte less", encoded(car).map { it.with(it.content.copyOf(4)) })
    }

    @Test
    fun whatIsHalfWipedOrWipedAndNotDeletedIsRefused() {
        assertRefused("a wiped thing that is not deleted", encoded(RepairsRules.wiped(car)))
        assertRefused("a wiped entry that is not deleted", encoded(RepairsRules.wiped(oilChange)))
        assertRefused("a wiped photo that is not deleted", encoded(oilChange, RepairsRules.wiped(photo)))
        val gone = oilChange.changed(deleted = true)
        assertRefused("a deleted entry without its title only", encoded(gone.copy(title = "")))
        assertRefused("a deleted entry with a day left", encoded(RepairsRules.wiped(gone).copy(day = 1)))
        assertRefused("a deleted photo with a size left", encoded(oilChange, RepairsRules.wiped(photo.changed(deleted = true)).copy(size = 1)))
        assertRefused("a wiped photo that names no entry", encoded(oilChange, RepairsRules.wiped(photo.changed(deleted = true))).map { it.with(ByteArray(it.content.size)) })
    }

    @Test
    fun aRecordThatNoAppWouldHaveWrittenIsRefused() {
        assertRefused("another type", listOf(otherRecord("note")))
        assertRefused("an ID that is not version 4", encoded(car.copy(record = fieldsOf("6f1c2b3a-4d5e-1f60-8a7b-9c0d1e2f3a4b"))))
        assertRefused("a photo whose ID is not version 4", encoded(oilChange, photo.copy(record = fieldsOf("../../databases/repairs"))))
        example.forEach { assertRefused("a ${it::class} twice", encoded(oilChange, it, it)) }
        listOf(-1, RecordTimes.LAST_MILLIS + 1).forEach { time ->
            assertRefused("changed at $time", encoded(car.copy(record = car.record.copy(updatedAt = time))))
            assertRefused("made at $time", encoded(car.copy(record = car.record.copy(createdAt = time))))
            assertRefused("deleted at $time", encoded(car.copy(record = car.record.copy(deletedAt = time))))
        }
        assertRefused("a photo whose entry is not there", encoded(car, photo))
        assertRefused("a wiped photo whose entry is not there", encoded(car, RepairsRules.wiped(photo.changed(deleted = true))))
        assertThrows(UnreadableBackupException::class.java) { content.checker(2) }
        assertThrows(UnreadableBackupException::class.java) { runBlocking { content.restore(ListedBackup(encoded(car), dataVersion = 2)) } }
    }

    @Test
    fun aStreamThatDoesNotFitItsPhotoIsRefused() {
        val photo = photo.copy(size = 3_000)
        val gone = RepairsRules.wiped(photo.changed(deleted = true))
        assertRefused("a stream with no photo", encoded(oilChange), listOf(PHOTO to stream()))
        assertRefused("the stream of an entry", encoded(oilChange, photo), listOf(ENTRY to stream()))
        assertRefused("a stream that is there twice", encoded(oilChange, photo), listOf(PHOTO to stream(), PHOTO to stream()))
        assertRefused("a stream that is a byte too long", encoded(oilChange, photo), listOf(PHOTO to stream() + 0))
        assertRefused("a stream that is a byte too short", encoded(oilChange, photo), listOf(PHOTO to stream(2_999)))
        assertRefused("the stream of a wiped photo", encoded(oilChange, gone), listOf(PHOTO to stream(0)))
    }

    // Writing.

    @Test
    fun theListHasEveryRecordOnceAndDeletedOnesOnlyWiped() {
        val car = repairs.addThing("Car")
        val inCar = repairs.add(content(car, "Oil change", cost = gel(18_000), next = NEXT_YEAR), listOf(repairs.newPhoto(), repairs.newPhoto(4_000)))
        val bike = repairs.addThing("Bike")
        val inBike = repairs.add(content(bike, "New chain", note = "Do not tell anybody"), listOf(repairs.newPhoto()))
        runBlocking {
            repository.deleteThing(bike, setOf(inBike))
            repository.sweep()
        }

        val listed = content.listed()

        assertEquals(listOf("thing", "thing", "entry", "entry", "photo", "photo", "photo"), listed.records.map { it.type })
        assertEquals(database.everything(), listed.records.map(RepairsBackupCodec::decode).toSet())
        assertEquals(setOf(bike, inBike), listed.records.filter { it.fields.deletedAt != null && it.type != "photo" }.map { it.fields.id }.toSet())
        assertTrue(listed.records.filter { it.fields.deletedAt != null }.all { it.content.none { byte -> byte in 'A'.code.toByte()..'z'.code.toByte() } || it.type == "photo" })
        assertEquals(checkNotNull(repairs.entry(inCar)).photos.map { it.id }, listed.files.keys.toList())
        assertEquals(StreamLength.of(3_000) + StreamLength.of(4_000), listed.bytes)
        assertEquals(0L, listed.leftOut)
        assertEquals(1, content.dataVersion)
    }

    @Test
    fun aDeletedRecordThatIsNotWipedStopsTheListBeforeItsFirstRecord() {
        listOf<Record<*>>(car, oilChange, photo).forEach { row ->
            val other = TestRepairs()
            try {
                when (row) {
                    is ThingEntity -> other.take(other.database.things(), row.changed(deleted = true))
                    is EntryEntity -> other.take(other.database.entries(), row.changed(deleted = true))
                    is PhotoEntity -> other.take(other.database.photos(), row.changed(deleted = true))
                }
                val sink = ListingSink()
                assertThrows("$row", NotWipedException::class.java) { runBlocking { other.backupContent().list(sink) } }
                assertEquals(emptyList<BackupRecord>(), sink.records)
                runBlocking { other.repository.sweep() }
                other.backupContent().listed()
            } finally {
                other.close()
            }
        }
    }

    /** The look for what is not wiped is in the read that gives the records. An earlier look would miss this deletion. */
    @Test
    fun aRecordDeletedRightBeforeTheRecordsAreReadStopsTheList() {
        val driver = BeforeATransaction()
        val other = TestRepairs(TestRepairs.memoryDatabase(driver))
        try {
            other.take(other.database.things(), car)
            driver.next = { it.execSQL("UPDATE thing SET deletedAt = updatedAt") }
            assertThrows(NotWipedException::class.java) { other.backupContent().listed() }
            assertNull("the deletion came", driver.next)
        } finally {
            other.close()
        }
    }

    /** Else the end of an **Undo** could take away a stream that is announced in the backup, and the backup would stop. */
    @Test
    fun whileItIsWrittenNoStreamGoes() {
        val entry = repairs.add(photos = listOf(repairs.newPhoto(), repairs.newPhoto()))
        val streams = repairs.streams()
        val scope = CoroutineScope(Dispatchers.IO)
        lateinit var sweep: Job
        val sink = object : BackupSink by ListingSink() {
            val files = mutableListOf<String>()

            override suspend fun file(id: String, length: Long, content: InputStream) {
                if (files.isEmpty()) {
                    repository.deleteEntry(entry)
                    sweep = scope.launch { repository.sweep() }
                    waitUntil { repairs.entryRow(entry).title.isEmpty() }
                    staysSo { repairs.streams() == streams }
                }
                files += id
                assertEquals(length.toInt(), content.readBytes().size)
            }
        }

        runBlocking { content.list(sink) }

        assertEquals(2, sink.files.size)
        runBlocking { sweep.join() }
        assertEquals("they go right after", emptySet<String>(), repairs.streams())
    }

    @Test
    fun manyRecordsAreListedAPageAtATimeEachOnce() {
        val page = RepairsBackupContent.RECORDS_AT_A_TIME
        // Two full pages and one more, one more than a page, and exactly one full page: the end of a full page is no end.
        val counts = mapOf("thing" to 2 * page + 1, "entry" to page + 1, "photo" to page)
        val columns = mapOf(
            "thing" to ("name" to "'Car'"),
            "entry" to (
                "thingId, kind, title, day, costMinor, currency, note, photoChanges, nextDay, nextMinute" to
                    "'', 0, 'Oil change', 20000, NULL, '', '', 0, NULL, NULL"
                ),
            "photo" to ("entryId, position, size, wrappedKey" to "'${TestIdSource.idNumber(1)}', 0, 3000, x'${SOME_KEY.toHex()}'"),
        )
        counts.forEach { (table, count) ->
            val (names, values) = columns.getValue(table)
            repairs.sql(
                "WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < $count) " +
                    "INSERT INTO $table (changeNumber, id, createdAt, updatedAt, deletedAt, $names) " +
                    "SELECT x, printf('00000000-0000-4000-8000-%012x', x), 1, 1, NULL, $values FROM n",
            )
        }

        val listed = content.listed()

        counts.forEach { (table, count) ->
            assertEquals(table, (1L..count).toList(), listed.records.filter { it.type == table }.map { it.fields.id.takeLast(12).toLong(16) })
        }
        assertEquals("no stream is here", page.toLong() to 0, listed.leftOut to listed.files.size)
    }

    /** Only sync brings a photo before its entry, or an entry before its thing. */
    @Test
    fun aPhotoWhoseEntryIsNotHereStaysOutAndAnEntryWhoseThingIsNotHereGoesIn() {
        repairs.take(database.entries(), oilChange)
        val stray = photoOf(TestIdSource.idNumber(601), TestIdSource.idNumber(602))
        repairs.take(database.photos(), stray)
        repairs.writeStream(stray.record.id)

        val listed = content.listed()

        assertEquals(encoded(oilChange).map { it.fields }, listed.records.map { it.fields })
        assertEquals("not even counted", 0L, listed.leftOut)
        assertEquals(emptySet<String>(), listed.files.keys)
        check(listed.records, listed.files.toList())
    }

    // Restoring.

    @Test
    fun theSameBackupAgainWritesNothing() {
        restore(encoded(*example.toTypedArray()))
        val before = database.everything() to runBlocking { listOf(database.things().find(CAR), database.entries().find(ENTRY), database.photos().find(PHOTO)) }
        assertEquals(example.toSet(), before.first)

        restore(encoded(*example.toTypedArray()))

        val after = database.everything() to runBlocking { listOf(database.things().find(CAR), database.entries().find(ENTRY), database.photos().find(PHOTO)) }
        assertEquals("with the change numbers", before, after)
    }

    @Test
    fun theNewerEditWinsAndTheStoredOneWinsATie() {
        restore(encoded(oilChange))
        restore(encoded(oilChange.changed().copy(title = "Newer in the backup")))
        assertEquals("Newer in the backup", repairs.entryRow(ENTRY).title)
        restore(encoded(oilChange.changed().copy(title = "At the same time")))
        assertEquals("Newer in the backup", repairs.entryRow(ENTRY).title)
        restore(encoded(oilChange))
        assertEquals("the older one of the backup", "Newer in the backup", repairs.entryRow(ENTRY).title)
    }

    @Test
    fun anEntryWhoseThingIsNotInTheBackupShowsInOther() {
        restore(encoded(oilChange))
        assertEquals(listOf(ENTRY), runBlocking { repository.currentThing(OTHER) }.entries.map { it.id })
        restore(encoded(car))
        assertEquals("and in its thing once that comes", listOf(ENTRY), runBlocking { repository.currentThing(CAR) }.entries.map { it.id })
    }

    /** A count is a limit of an add, never of a restore. */
    @Test
    fun aRestoreBringsMoreThanTheFormWouldAdd() {
        val photos = List(RepairsLimits.MOST_PHOTOS + 1) { photoOf(TestIdSource.idNumber(700L + it), ENTRY, position = it % 8) }
        val things = List(RepairsLimits.MOST_THINGS + 1) { ThingEntity(fieldsOf(TestIdSource.idNumber(800L + it)), 0, "Thing $it") }

        restore(encoded(oilChange, *photos.toTypedArray(), *things.toTypedArray()), photos.map { it.record.id to stream() })

        assertEquals(RepairsLimits.MOST_PHOTOS + 1, checkNotNull(repairs.entry(ENTRY)).photos.size)
        assertEquals(photos.map { it.record.id }.toSet(), repairs.streams())
        assertEquals(RepairsLimits.MOST_THINGS + 1, runBlocking { database.things().shownCount() })
    }

    /** An entry deleted on another phone after a photo came to it there: the photo goes with the time of its entry (ADR 0046). */
    @Test
    fun aPhotoOlderThanItsDeletedEntryGoesWithItAfterTheRestore() {
        val gone = RepairsRules.wiped(oilChange.changed(later = 5, deleted = true))
        val older = photo.copy(size = 3_000)
        val asNew = photoOf(TestIdSource.idNumber(701), ENTRY).changed(later = 5)

        restore(encoded(gone, older, asNew), listOf(PHOTO to stream(), asNew.record.id to stream()))

        val fields = repairs.photoRow(PHOTO).record
        assertEquals(gone.record.updatedAt to gone.record.updatedAt, fields.updatedAt to fields.deletedAt)
        assertEquals("" to 0L, repairs.entryRow(ENTRY).title to repairs.photoRow(PHOTO).size)
        assertNull("one as new as the deletion stays, and shows nowhere", repairs.photoRow(asNew.record.id).record.deletedAt)
        assertEquals(setOf(asNew.record.id), repairs.streams())
    }

    /** The sweep would take it away again, but a picture that was deleted must not come back even for a moment. */
    @Test
    fun theStreamOfAPhotoThatIsDeletedHereDoesNotMoveIn() {
        val entry = repairs.add(photos = listOf(repairs.newPhoto()))
        val backup = content.listed()
        runBlocking { repository.deleteEntry(entry) }
        repairs.streams().forEach { check(File(repairs.store.folder, it).delete()) }

        runBlocking { repairs.backupContent(afterRestore = {}).restore(backup.checked()) }

        assertEquals(emptySet<String>(), repairs.streams())
    }

    @Test
    fun aRestoreThatTheDatabaseRefusesInItsLastTableWritesNothingAndMovesNoReminder() {
        repairs.add(content(title = "Boiler"))
        val before = database.everything()
        repairs.refuseWrites("photo")
        val moves = mutableListOf<Map<String, NextOne?>>()
        val content = repairs.backupContent(NotedMoves { _, moved -> moves += moved })

        assertThrows(SQLException::class.java) { restore(encoded(*example.toTypedArray()), into = content) }

        assertEquals(before, database.everything())
        assertEquals(emptyList<Any>(), moves)
        repairs.acceptWrites("photo")
        restore(encoded(*example.toTypedArray()), into = content)
        assertEquals(before + example, database.everything())
        assertEquals(listOf(mapOf(ENTRY to NEXT_YEAR)), moves)
    }

    // What the reminders are told (docs/apps/repairs/spec.md, "When it reminds").

    @Test
    fun onlyAnEntryWhoseNextOneIsAnotherThanBeforeCountsFromNow() {
        val stored = oilChange.changed(later = 10)
        fun moveOf(before: EntryEntity?, inBackup: EntryEntity): Map<String, NextOne?>? {
            val moves = mutableListOf<Pair<Long, Map<String, NextOne?>>>()
            val phone = TestRepairs()
            try {
                before?.let { phone.take(phone.database.entries(), it) }
                restore(encoded(inBackup), into = phone.backupContent(NotedMoves { began, moved -> moves += began to moved }))
            } finally {
                phone.close()
            }
            assertTrue("it counts from the restore", moves.all { it.first == NOON })
            return moves.singleOrNull()?.second
        }
        val later = stored.changed()
        val noNext = later.copy(nextDay = null, nextMinute = null)

        assertEquals("new", mapOf(ENTRY to NEXT_YEAR), moveOf(null, stored))
        assertNull("new, with none", moveOf(null, noNext))
        assertEquals("back after a delete", mapOf(ENTRY to NEXT_YEAR), moveOf(stored.copy(record = stored.record.copy(deletedAt = 1)), later))
        assertEquals("another time", mapOf(ENTRY to NEXT_YEAR.copy(minute = 541)), moveOf(stored, later.copy(nextMinute = 541)))
        assertEquals("another day", mapOf(ENTRY to NEXT_YEAR.copy(day = NEXT_YEAR.day.plusDays(1))), moveOf(stored, later.copy(nextDay = 21_177)))
        assertEquals("a first one", mapOf(ENTRY to NEXT_YEAR), moveOf(stored.copy(nextDay = null, nextMinute = null), later))
        assertEquals("gone", mapOf(ENTRY to null), moveOf(stored, noNext))
        assertEquals("deleted", mapOf(ENTRY to null), moveOf(stored, RepairsRules.wiped(stored.changed(deleted = true))))
        assertNull("deleted with none", moveOf(stored.copy(nextDay = null, nextMinute = null), RepairsRules.wiped(stored.changed(deleted = true))))
        assertNull("the same next one with other words", moveOf(stored, later.copy(title = "Oil and filter", thingId = OTHER)))
        assertNull("the same record", moveOf(stored, stored.copy(nextMinute = 541)))
        assertNull("an older version", moveOf(stored, oilChange.copy(nextMinute = 541)))
    }

    /** What the reminders and the streams have to do comes after the records, in this order. */
    @Test
    fun theRemindersFollowBeforeTheStreamsMoveInAndTheSweepComesLast() {
        val photo = photo.copy(size = 3_000)
        val steps = mutableListOf<String>()
        val content = repairs.backupContent(NotedMoves { _, _ -> steps += "reminders, with ${database.everything().size} records and ${repairs.streams().size} streams" }) {
            steps += "sweep, with ${repairs.streams().size} streams"
        }
        val backup = ListedBackup(encoded(car, oilChange, photo), listOf(PHOTO to stream())) { if (it == 1) steps += "streams" }

        runBlocking { content.restore(backup) }

        assertEquals(listOf("reminders, with 3 records and 0 streams", "streams", "sweep, with 1 streams"), steps)
    }

    @Test
    fun aRestoreIntoAnEmptyRepairsGivesExactlyWhatWasThere() {
        val car = repairs.addThing("Car")
        val service = repairs.add(content(car, kind = EntryKind.SERVICE, cost = gel(18_000), note = "5W-30", next = NEXT_YEAR), List(3) { repairs.newPhoto(3_000L + it) })
        val gone = repairs.add(content(title = "Boiler"), listOf(repairs.newPhoto()))
        runBlocking {
            repository.deleteEntry(gone)
            repository.sweep()
        }
        val listed = content.listed()
        val other = TestRepairs(phone = PhoneContext(context.cacheDir.resolve("other")))
        try {
            runBlocking { other.backupContent().restore(listed.checked()) }

            assertEquals(database.everything(), other.database.everything())
            assertEquals(repairs.entry(service), other.entry(service))
            assertNotNull(other.entry(service))
            assertEquals(repairs.streams(), other.streams())
            repairs.streams().forEach { assertArrayEquals(repairs.store.stream(it).readBytes(), other.store.stream(it).readBytes()) }
        } finally {
            other.close()
        }
    }

    private companion object {
        const val CAR = "6f1c2b3a-4d5e-4f60-8a7b-9c0d1e2f3a4b"
        const val ENTRY = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        const val PHOTO = "0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff"
    }
}
