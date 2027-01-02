package app.shkriuss.feature.calendar

import android.database.SQLException
import androidx.room3.useWriterConnection
import androidx.sqlite.execSQL
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.backup.NotWipedException
import app.shkriuss.core.backup.UnreadableBackupException
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.testing.BeforeATransaction
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.calendar.data.CalendarEntity
import app.shkriuss.feature.calendar.data.EventEntity
import app.shkriuss.feature.calendar.data.OccurrenceEntity
import app.shkriuss.feature.calendar.data.SettingsEntity
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The records of Calendar in a backup (docs/apps/calendar/spec.md, "Backup
 * contents"): the bytes of the example there and of the wiped forms, the
 * list of every record, a restore by the rule "the newest edit wins", what
 * a restore refuses, and a restore that stops on the way. How they get
 * into a file and out of it is tested in `core/backup`, and with Calendar's
 * own parts, the reminders too, in [CalendarBackupTest].
 */
@RunWith(RobolectricTestRunner::class)
class CalendarBackupContentTest {
    private val phone = CalendarParts()
    private val database get() = phone.database
    private val repository get() = phone.repository
    private val content = phone.backupContent()

    @After
    fun close() = phone.close()

    // The example of the specification.

    private val work = CalendarEntity(fields(WORK), 0, "Work", colour = 1, shown = 1)
    private val standup = EventEntity(
        fields(STANDUP_ID), 0, WORK, "Standup", "Room 2", note = "",
        allDay = 0, startDay = DAY_NOV_16, startMinute = 840, endDay = DAY_NOV_16, endMinute = 900, zone = "Asia/Tbilisi",
        repeat = 2, every = 2, weekdays = 1 + 8, lastDay = 20_999,
        remind1 = 15, remind2 = 1_440, remind3 = null,
    )
    private val moved = OccurrenceEntity(
        fields(ID_1), 0, STANDUP_ID, originalDay = DAY_NOV_16 + 3, cancelled = 0, "Standup", "Room 5", note = "",
        allDay = 0, startDay = DAY_NOV_16 + 4, startMinute = 600, endDay = DAY_NOV_16 + 4, endMinute = 660, zone = "Asia/Tbilisi",
        remind1 = 15, remind2 = null, remind3 = null,
    )
    private val cancelled = CalendarRules.cancelled(moved.copy(record = fields(ID_2), originalDay = DAY_NOV_16 + 14))
    private val everythingShown = SettingsEntity(fields(ID_3), 0, 1, 1, 1)

    private val example = listOf(work, standup, moved, cancelled, everythingShown)

    /** An event with nothing that it need not have: once, all day, with no place, note or reminder, in My calendar. */
    private val plain = standup.copy(
        calendarId = "", place = "", allDay = 1, startMinute = null, endMinute = null, zone = "",
        repeat = 0, every = 0, weekdays = 0, lastDay = null, remind1 = null, remind2 = null,
    )

    private fun RecordFields.deleted(at: Long = 3_000) = copy(updatedAt = at, deletedAt = at)

    private fun <T : Record<T>> T.deleted(at: Long = 3_000): T = withRecord(record.deleted(at), 0)

    private fun BackupRecord.with(content: ByteArray) = BackupRecord(type, fields, content)

    /** Checks and restores [records], as Calendar does one after the other: what the check takes, the restore takes. */
    private fun restore(records: List<BackupRecord>, into: CalendarBackupContent = content) = runBlocking {
        into.checker(CalendarBackupContent.DATA_VERSION).let { checks ->
            records.forEach(checks::record)
            checks.end()
        }
        into.restore(ListedBackup(records))
    }

    /** The check and the restore each refuse [records], after a good record that must not stay either. */
    private fun assertRefused(vararg records: BackupRecord) {
        val good = CalendarBackupCodec.encode(work.copy(record = fields(TestIdSource.idNumber(999)), name = "Good"))
        val before = database.everything()
        records.forEach { record ->
            val name = "${record.type} ${record.fields} ${record.content.toHex()}"
            assertThrows("The check took $name", UnreadableBackupException::class.java) {
                content.checker(CalendarBackupContent.DATA_VERSION).record(record)
            }
            assertThrows("The restore took $name", UnreadableBackupException::class.java) {
                runBlocking { content.restore(ListedBackup(listOf(good, record))) }
            }
            assertEquals("Something changed after $name", before, database.everything())
        }
    }

    private fun assertBothWays(vararg rows: Record<*>) = rows.forEach { assertEquals(it, CalendarBackupCodec.decode(CalendarBackupCodec.encode(it))) }

    private fun event(id: String): EventEntity = runBlocking { checkNotNull(database.events().find(id)) }

    private fun occurrence(id: String): OccurrenceEntity = runBlocking { checkNotNull(database.occurrences().find(id)) }

    // The bytes.

    @Test
    fun theExampleOfTheSpecificationIsItsBytes() {
        val bytes = listOf(
            "01 01 0004 576f726b",
            "6f1c2b3a4d5e4f608a7b9c0d1e2f3a4b 00 00005125 00000348 00005125 00000384 02 02 09 00005207 0000000f 000005a0 80000000 " +
                "0c 417369612f5462696c697369 0007 5374616e647570 0006 526f6f6d2032 0000",
            "7c9e6679742540de944be07fc1f90ae7 00005128 00 00 00005129 00000258 00005129 00000294 0000000f 80000000 80000000 " +
                "0c 417369612f5462696c697369 0007 5374616e647570 0006 526f6f6d2035 0000",
            "7c9e6679742540de944be07fc1f90ae7 00005133 01 00 00000000 ffffffff 00000000 ffffffff 80000000 80000000 80000000 00 0000 0000 0000",
            "01 01 01",
        )
        val types = listOf("calendar", "event", "occurrence", "occurrence", "settings")

        assertEquals(bytes.map { it.replace(" ", "") }, encoded(*example.toTypedArray()).map { it.content.toHex() })
        assertEquals(types, encoded(*example.toTypedArray()).map { it.type })
        assertEquals(example.map { it.record }, encoded(*example.toTypedArray()).map { it.fields })
        // The other way, from the bytes of the specification and not from what this app wrote.
        val read = example.indices.map { CalendarBackupCodec.decode(BackupRecord(types[it], example[it].record, bytes[it].fromHex())) }
        assertEquals(example, read)
    }

    @Test
    fun theWipedFormsAreTheirBytesAndGoBothWays() {
        val wiped = listOf(CalendarRules.wiped(work.deleted()), CalendarRules.wiped(standup.deleted()), CalendarRules.wiped(moved.deleted()))

        assertEquals(
            listOf(WIPED_CALENDAR, WIPED_EVENT, WIPED_OCCURRENCE).map { it.replace(" ", "") },
            encoded(*wiped.toTypedArray()).map { it.content.toHex() },
        )
        assertBothWays(*wiped.toTypedArray())
    }

    @Test
    fun theLongestTextsAndTheEndsOfEveryNumberGoBothWays() {
        // One bell is four bytes in UTF-8 and two in the memory of the app.
        val bell = "🔔"
        val longest = standup.copy(title = bell.repeat(200), place = bell.repeat(200), note = bell.repeat(2_000), zone = "A".repeat(64))
        val record = CalendarBackupCodec.encode(longest)
        assertEquals(59 + 64 + 800 + 800 + 8_000, record.content.size)
        assertBothWays(longest, work.copy(name = bell.repeat(60)), moved.copy(title = bell.repeat(200), place = bell.repeat(200), note = bell.repeat(2_000)))

        assertBothWays(
            plain,
            // The first and the last day, the longest event and the longest repeating one.
            plain.copy(startDay = 0, endDay = 0),
            plain.copy(startDay = 0, endDay = 366),
            plain.copy(startDay = LAST_DAY, endDay = LAST_DAY),
            standup.copy(endDay = DAY_NOV_16 + 31, startMinute = 1_439, endMinute = 0, lastDay = LAST_DAY),
            standup.copy(startMinute = 0, endMinute = 1_439, every = 99, weekdays = 127, lastDay = null),
            standup.copy(repeat = 1, every = 1, weekdays = 0, lastDay = DAY_NOV_16),
            standup.copy(repeat = 3, weekdays = 0),
            standup.copy(repeat = 4, weekdays = 0),
            // Every reminder there can be, and on the day itself for all day: -1 is a reminder, not "none".
            standup.copy(remind1 = 0, remind2 = 1, remind3 = 40_320),
            plain.copy(remind1 = -1_439, remind2 = -1, remind3 = 40_320),
            moved.copy(originalDay = 0, allDay = 1, startMinute = null, endMinute = null, zone = "", remind1 = -1),
            moved.copy(originalDay = LAST_DAY, startDay = 0, endDay = 366),
            work.copy(colour = 0, shown = 0),
            work.copy(colour = 7),
            everythingShown.copy(showMine = 0),
            everythingShown.copy(showHolidays = 0),
            everythingShown.copy(showFeasts = 0),
        )
    }

    @Test
    fun aTextOfManyLinesAndScriptsKeepsEachCharacter() = assertBothWays(
        standup.copy(title = "შეხვედრა გუნდთან", place = "Café „Leila“, 2nd floor", note = "First line\n\n  third, \"quoted\"\nΩ≈ç√ 株式 👩‍💻"),
    )

    // Writing.

    @Test
    fun theListHasEveryRecordOnceAndDeletedOnesOnlyWiped() = runBlocking {
        val job = phone.addCalendar("Work")
        val kept = phone.addStandup(job.id)
        repository.changeDate(kept, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Changed"))
        repository.deleteDate(kept, day("2026-11-30"))
        val gone = phone.addStandup()
        repository.changeDate(gone, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Changed"))
        repository.deleteEvent(gone)
        repository.deleteCalendar(phone.addCalendar("Old").id, emptySet())
        repository.flipShown(ShownGroup.FEASTS)
        repository.sweep()

        val sink = ListingSink()
        content.list(sink)

        assertEquals(
            listOf("calendar", "calendar", "event", "event", "occurrence", "occurrence", "occurrence", "settings"),
            sink.records.map { it.type },
        )
        assertEquals("Calendar has no files to leave out", listOf(0L), sink.leftOut)
        assertEquals(database.everything(), sink.records.map(CalendarBackupCodec::decode).toSet())
        assertEquals(
            listOf(WIPED_CALENDAR, WIPED_EVENT, WIPED_OCCURRENCE).map { it.replace(" ", "") },
            sink.records.filter { it.fields.isDeleted }.map { it.content.toHex() },
        )
        assertEquals(1, content.dataVersion)
    }

    /** What the user can see of an event without its calendar, or of a date without its event, comes back with the other (spec, point 1). */
    @Test
    fun whatNamesARecordThatIsNotHereIsListedToo() {
        restore(encoded(standup, moved, cancelled))
        assertEquals(encoded(standup, moved, cancelled).map { it.content.toHex() }, content.listed().map { it.content.toHex() })
    }

    @Test
    fun aDeletedRecordThatIsNotWipedStopsTheListBeforeItsFirstRecord() {
        // Each made outside Calendar, with its content, one type at a time.
        listOf(work.deleted(), standup.deleted(), moved.deleted(), cancelled.deleted()).forEach { row ->
            val other = CalendarParts()
            try {
                val sink = ListingSink()
                other.addStandup()
                // A restore whose sweep does not run.
                val withoutASweep = CalendarBackupContent(other.database, other.clock, other.ids) { write -> write() }
                restore(encoded(row), into = withoutASweep)
                assertThrows("$row", NotWipedException::class.java) { runBlocking { withoutASweep.list(sink) } }
                assertEquals(emptyList<BackupRecord>(), sink.records)
                runBlocking { other.repository.sweep() }
                assertEquals(2, withoutASweep.listed().size)
            } finally {
                other.close()
            }
        }
    }

    /** The look for what is not wiped is in the read that gives the records. An earlier look would miss this deletion. */
    @Test
    fun aRecordDeletedRightBeforeTheRecordsAreReadStopsTheList() {
        val driver = BeforeATransaction()
        val other = memoryDatabase(driver)
        try {
            val itsContent = CalendarBackupContent(other, phone.clock, phone.ids) { write -> write() }
            restore(encoded(standup), into = itsContent)
            driver.next = { it.execSQL("UPDATE event SET deletedAt = updatedAt") }
            assertThrows(NotWipedException::class.java) { itsContent.listed() }
            assertNull("the deletion came", driver.next)
        } finally {
            other.close()
        }
    }

    @Test
    fun manyRecordsAreListedAPageAtATimeEachOnce() {
        val page = CalendarBackupContent.RECORDS_AT_A_TIME
        restore(encoded(standup, moved))
        // Two full pages and one more, then exactly one full page: the end of a full page is no end.
        database.fill("event", STANDUP_ID, 2 * page)
        database.fill("occurrence", ID_1, page - 1)

        val records = content.listed()

        assertEquals(mapOf("event" to 2 * page + 1, "occurrence" to page), records.groupingBy { it.type }.eachCount())
        assertEquals(records.size, records.distinctBy { it.type to it.fields.id }.size)
    }

    // Restoring.

    @Test
    fun aRestoreIntoAnEmptyAppGivesExactlyWhatWasThere() = runBlocking {
        val job = phone.addCalendar("Work", CalendarColour.PINK)
        val standup = phone.addStandup(job.id)
        repository.changeDate(standup, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Changed", note = "Two\nlines"))
        repository.deleteDate(standup, day("2026-11-30"))
        phone.add(newEvent("Birthday", Timing(allDay(NOV_16), EventRepeat(RepeatKind.YEARLY)), reminders = listOf(-600, 1_440)))
        repository.deleteEvent(phone.add(newEvent("Gone", once(allDay(NOV_16)))))
        repository.flipShown(ShownGroup.HOLIDAYS)
        repository.sweep()
        val other = CalendarParts(IdSource.RandomUuid)
        try {
            restore(content.listed(), into = other.backupContent())

            assertEquals(database.everything(), other.database.everything())
            assertEquals(phone.event(standup), other.event(standup))
            assertEquals(phone.opened(standup, "2026-11-19"), other.opened(standup, "2026-11-19"))
            assertNull("the cancelled one", other.opened(standup, "2026-11-30"))
        } finally {
            other.close()
        }
    }

    @Test
    fun theSameBackupAgainWritesNothing() {
        fun changeNumbers() = runBlocking {
            (database.calendars().every() + database.events().every() + database.occurrences().every() + database.settings().every()).map { it.changeNumber }
        }
        restore(encoded(*example.toTypedArray()))
        val once = database.everything()
        val numbers = changeNumbers()

        restore(encoded(*example.toTypedArray()))

        assertEquals(once, database.everything())
        assertEquals(numbers, changeNumbers())
    }

    @Test
    fun theNewerEditWinsAndTheStoredOneWinsATie() {
        restore(encoded(*example.toTypedArray()))

        restore(encoded(standup.copy(record = fields(STANDUP_ID, updatedAt = 1_001), title = "Newer in the backup")))
        assertEquals("Newer in the backup", event(STANDUP_ID).title)
        restore(encoded(standup.copy(record = fields(STANDUP_ID, updatedAt = 1_001), title = "At the same time")))
        assertEquals("Newer in the backup", event(STANDUP_ID).title)
        restore(encoded(standup))
        assertEquals("the older one of the backup", "Newer in the backup", event(STANDUP_ID).title)
    }

    @Test
    fun aDeletionAfterTheBackupStaysAndADeletionInTheBackupComes() = runBlocking {
        val id = phone.addStandup()
        repository.changeDate(id, day("2026-11-19"), EventEdit(wasAllDay = false, title = "Changed"))
        val backup = content.listed()
        phone.clock.advanceBy(60_000)
        repository.deleteEvent(id)
        repository.sweep()
        val gone = database.everything()

        restore(backup)
        assertEquals("the deletion is the newer edit", gone, database.everything())

        val other = CalendarParts(IdSource.RandomUuid)
        try {
            restore(backup, into = other.backupContent())
            assertNotNull(other.event(id))
            restore(content.listed(), into = other.backupContent())
            assertNull(other.event(id))
            assertEquals(gone, other.database.everything())
        } finally {
            other.close()
        }
    }

    @Test
    fun aDateWithoutItsEventIsTakenAndCountsOnceTheEventComes() {
        restore(encoded(moved, cancelled))
        assertEquals(setOf(moved, cancelled), database.everything())

        restore(encoded(standup))
        assertEquals("Room 5", phone.opened(STANDUP_ID, "2026-11-19")?.item?.place)
        assertNull(phone.opened(STANDUP_ID, "2026-11-30"))
        assertNull("in My calendar until its own comes", phone.opened(STANDUP_ID, "2026-12-03")?.calendar)

        restore(encoded(work))
        assertEquals("Work", phone.opened(STANDUP_ID, "2026-12-03")?.calendar?.name)
    }

    /** The sweep after a restore ("Deleting and the wipe", points 4 and 6). */
    @Test
    fun afterARestoreWhatIsDeletedIsWipedAndAChangedDateThatLostToo() {
        // Made outside Calendar: a deleted event that still has its content. It is within the limits, so it is taken.
        restore(encoded(standup, moved))
        restore(encoded(plain.copy(record = fields(ID_3).deleted()), cancelled.copy(record = fields(ID_2, updatedAt = 5_000), originalDay = moved.originalDay)))

        assertEquals(CalendarRules.wiped(event(ID_3)), event(ID_3))
        val lost = occurrence(ID_1)
        assertEquals("it lost to the one that was cancelled later", 5_000L, lost.record.deletedAt)
        assertEquals("at its time", 5_000L, lost.record.updatedAt)
        assertEquals("and is wiped", CalendarRules.wiped(lost), lost)
        assertEquals("the one that counts stays", 1, occurrence(ID_2).cancelled)
    }

    /** The words of the date were changed here, and leave the file of the database too, as after a wipe. */
    @Test
    fun aDateThatWasChangedHereAndCancelledLaterElsewhereLeavesItsWordsNowhere() {
        restore(encoded(standup, moved))
        // The number in the file for "nothing was cleared since it was written anew" (core/data, Rewrite.kt).
        database.sql("PRAGMA application_id = 100")
        restore(encoded(moved.copy(place = "Room 6", record = fields(ID_1, updatedAt = 2_000)), cancelled))
        assertEquals("neither a change nor a new cancelled date clears words", 100, rewriteState())
        restore(encoded(cancelled.copy(record = fields(ID_1, updatedAt = 1_500), originalDay = moved.originalDay)))
        assertEquals("an older cancel is not taken", 100, rewriteState())

        restore(encoded(cancelled.copy(record = fields(ID_1, updatedAt = 3_000), originalDay = moved.originalDay)))

        assertEquals("", occurrence(ID_1).title)
        assertEquals("the next checkpoint writes the file anew", 0, rewriteState())
    }

    private fun rewriteState(): Int = runBlocking {
        database.useWriterConnection { connection -> connection.usePrepared("PRAGMA application_id") { if (it.step()) it.getInt(0) else -1 } }
    }

    /** What follows gets the timing of each item that the restore took and that can remind, and of no other. */
    @Test
    fun whatFollowsLearnsWhichItemsNowRemindAnew() {
        val taken = ArrayList<Map<String, String>>()
        val telling = CalendarBackupContent(database, phone.clock, phone.ids) { write -> taken += write() }
        val birthday = plain.copy(record = fields(ID_3), remind1 = -600)
        restore(encoded(work, standup, moved, cancelled, everythingShown, birthday, plain.copy(record = fields(ID_4))), into = telling)
        assertEquals(setOf(STANDUP_ID, ID_1, ID_3), taken.single().keys)
        assertEquals(phone.event(STANDUP_ID)?.timingKey, taken.single()[STANDUP_ID])
        assertEquals(phone.event(ID_3)?.timingKey, taken.single()[ID_3])
        assertEquals(occurrence(ID_1).toItem(eventCalendarId = null).timingKey, taken.single()[ID_1])

        restore(encoded(standup, moved), into = telling)
        assertEquals("the same as here, the event and the single date", emptyMap<String, String>(), taken.last())

        restore(encoded(standup.copy(record = fields(STANDUP_ID, updatedAt = 2_000)), moved.copy(record = fields(ID_1, updatedAt = 2_000))), into = telling)
        assertEquals("newer than here", setOf(STANDUP_ID, ID_1), taken.last().keys)
        restore(encoded(standup, moved), into = telling)
        assertEquals("older than here", emptyMap<String, String>(), taken.last())

        restore(encoded(moved.deleted(), birthday.deleted()), into = telling)
        assertEquals("both are deleted", emptyMap<String, String>(), taken.last())
    }

    /** In one transaction: nothing of a backup stays when the storage refuses a record of it, whichever it is. */
    @Test
    fun aRestoreThatTheStorageRefusesOnTheWayChangesNothing() {
        phone.addStandup()
        val before = database.everything()
        listOf("calendar", "event", "occurrence", "settings").forEach { table ->
            database.refuseWritesTo(table)
            assertThrows(table, SQLException::class.java) { runBlocking { content.restore(ListedBackup(encoded(*example.toTypedArray()))) } }
            database.acceptWritesTo(table)
            assertEquals(table, before, database.everything())
        }

        restore(encoded(*example.toTypedArray()))
        assertEquals("the next restore takes it all", before + example, database.everything())
    }

    /** As when the backup cannot be read any further, or Calendar is stopped. */
    @Test
    fun aRestoreThatStopsAtAnyRecordChangesNothing() {
        phone.addStandup()
        val before = database.everything()
        example.indices.forEach { stop ->
            val backup = ListedBackup(encoded(*example.toTypedArray()), before = { if (it == stop) throw IOException("stopped") })
            assertThrows(IOException::class.java) { runBlocking { content.restore(backup) } }
            assertEquals("stopped before record $stop", before, database.everything())
        }
    }

    // What a restore refuses.

    @Test
    fun anotherTypeOrAnotherLengthIsRefused() {
        val records = encoded(work, standup, moved, everythingShown)
        records.forEach { record ->
            val bytes = record.content
            assertRefused(
                BackupRecord("note", record.fields, bytes),
                BackupRecord(record.type.uppercase(), record.fields, bytes),
                record.with(bytes + 0),
                // Cut off at any byte.
                *bytes.indices.map { record.with(bytes.copyOf(it)) }.toTypedArray(),
            )
            // A record of one type with the bytes of another.
            assertRefused(*records.filter { it != record }.map { BackupRecord(it.type, it.fields, bytes) }.toTypedArray())
        }
        // The length of the zone or of a text says one byte more or less than there is.
        val lengths = listOf(
            records[0] to listOf(3 to 4),
            records[1] to listOf(52 to 12, 66 to 7, 75 to 6, 83 to 0),
            records[2] to listOf(50 to 12, 64 to 7, 73 to 6, 81 to 0),
        )
        lengths.forEach { (record, places) ->
            places.forEach { (at, length) ->
                assertEquals("byte $at of ${record.type} is that length", length, record.content[at].toInt())
                listOf(length + 1, length - 1).filter { it >= 0 }.forEach { wrong ->
                    assertRefused(record.with(record.content.copyOf().also { it[at] = wrong.toByte() }))
                }
            }
        }
        // Lengths of 65,535 and 255, which no signed number of their size can hold.
        assertRefused(
            records[0].with("01 01 ffff 576f726b".fromHex()),
            records[1].with(records[1].content.copyOf().also { it[52] = -1 }),
        )
    }

    @Test
    fun aTextThatIsNotUtf8IsRefusedAndAZoneWithAnotherCharacter() {
        // A lone second byte, a byte that UTF-8 never has, half of a pair, a zero in two bytes, and a character cut off.
        listOf("80", "ff", "eda080", "c080", "e282").forEach { bad ->
            val text = "%04x".format(bad.length / 2) + bad
            assertRefused(
                BackupRecord("calendar", work.record, "0101 $text".fromHex()),
                *listOf("$text 0000 0000", "0001 41 $text 0000", "0001 41 0000 $text").flatMap { texts ->
                    listOf(
                        CalendarBackupCodec.encode(plain).let { it.with(it.content.copyOf(53) + texts.fromHex()) },
                        CalendarBackupCodec.encode(moved).let { it.with(it.content.copyOf(63) + texts.fromHex()) },
                    )
                }.toTypedArray(),
            )
        }
        // "Asia Tbilisi", "é" in one byte and in two, and a zero.
        listOf("0c 4173696120 5462696c697369", "01 e9", "02 c3a9", "02 4100").forEach { zone ->
            assertRefused(
                CalendarBackupCodec.encode(standup).let { it.with(it.content.copyOf(52) + "$zone 0001 41 0000 0000".fromHex()) },
                CalendarBackupCodec.encode(moved).let { it.with(it.content.copyOf(50) + "$zone 0001 41 0000 0000".fromHex()) },
            )
        }
    }

    @Test
    fun anyValueOutsideItsLimitsIsRefused() {
        assertRefused(
            *encoded(
                work.copy(name = ""),
                work.copy(name = " Work"),
                work.copy(name = "Two\nlines"),
                work.copy(name = "x".repeat(61)),
                work.copy(colour = 8),
                work.copy(colour = 255),
                work.copy(shown = 2),
                everythingShown.copy(showMine = 2),
                everythingShown.copy(showHolidays = 2),
                everythingShown.copy(showFeasts = 255),
                standup.copy(calendarId = NOT_V4),
                standup.copy(repeat = 5),
                standup.copy(repeat = 0),
                standup.copy(every = 0),
                standup.copy(every = 100),
                standup.copy(weekdays = 0),
                standup.copy(weekdays = 128 + 1),
                // Not on the Monday it starts, and days of the week for every day.
                standup.copy(weekdays = 8),
                standup.copy(repeat = 1),
                standup.copy(lastDay = DAY_NOV_16 - 1),
                standup.copy(lastDay = LAST_DAY + 1),
                standup.copy(lastDay = -2),
                standup.copy(endDay = DAY_NOV_16 + 32),
                plain.copy(every = 1),
                plain.copy(weekdays = 1),
                plain.copy(lastDay = DAY_NOV_16),
                moved.copy(eventId = ""),
                moved.copy(eventId = NOT_V4),
                moved.copy(originalDay = -1),
                moved.copy(originalDay = LAST_DAY + 1),
                moved.copy(cancelled = 1),
                moved.copy(cancelled = 2),
                cancelled.copy(eventId = ""),
                cancelled.copy(title = "Standup"),
                cancelled.copy(startDay = 1),
                cancelled.copy(remind1 = 0),
                cancelled.copy(cancelled = 0),
            ).toTypedArray(),
        )
    }

    /** What an event and a changed date have in common, in each of the two. */
    @Test
    fun aTextATimeOrAReminderOutsideItsLimitsIsRefusedInAnEventAndInADate() {
        fun both(change: EventEntity.() -> EventEntity): List<Record<*>> {
            val event = standup.change()
            return listOf(
                event,
                moved.copy(
                    title = event.title, place = event.place, note = event.note, allDay = event.allDay, startDay = event.startDay,
                    startMinute = event.startMinute, endDay = event.endDay, endMinute = event.endMinute, zone = event.zone,
                    remind1 = event.remind1, remind2 = event.remind2, remind3 = event.remind3,
                ),
            )
        }
        val rows = listOf<EventEntity.() -> EventEntity>(
            { copy(title = "") },
            { copy(title = "x".repeat(201)) },
            { copy(title = "Two\nlines") },
            { copy(title = "ends in a space ") },
            { copy(place = "x".repeat(201)) },
            { copy(place = " ") },
            { copy(note = "x".repeat(2_001)) },
            { copy(note = "one\r\ntwo") },
            { copy(note = "\u0007") },
            { copy(zone = "") },
            { copy(zone = "x".repeat(65)) },
            { copy(allDay = 2) },
            { copy(allDay = 1) },
            { copy(allDay = 1, startMinute = null, endMinute = null) },
            { copy(allDay = 1, zone = "") },
            { copy(startMinute = null) },
            { copy(endMinute = null) },
            { copy(startMinute = 1_440, endDay = endDay + 1) },
            { copy(endMinute = 1_440) },
            { copy(startMinute = -2) },
            { copy(endMinute = 839) },
            { copy(endDay = startDay - 1) },
            { copy(endDay = startDay + 367) },
            { copy(startDay = -1) },
            { copy(startDay = LAST_DAY + 1, endDay = LAST_DAY + 1) },
            { copy(endDay = Int.MIN_VALUE) },
            { copy(remind1 = null) },
            { copy(remind2 = 15) },
            { copy(remind1 = 1_440, remind2 = 15) },
            { copy(remind2 = null, remind3 = 1_440) },
            { copy(remind1 = -1) },
            { copy(remind2 = 40_321) },
            { copy(remind3 = Int.MAX_VALUE) },
            { copy(allDay = 1, startMinute = null, endMinute = null, zone = "", remind1 = -1_440) },
        )
        assertRefused(*rows.flatMap { change -> both(change) }.map(CalendarBackupCodec::encode).toTypedArray())
    }

    @Test
    fun aWipedFormThatIsNotDeletedOrNotWholeIsRefused() {
        val calendar = CalendarRules.wiped(work.deleted())
        val event = CalendarRules.wiped(standup.deleted())
        val occurrence = CalendarRules.wiped(moved.deleted())
        assertRefused(
            *encoded(
                // Wiped and not deleted.
                CalendarRules.wiped(work),
                CalendarRules.wiped(standup),
                CalendarRules.wiped(moved),
                // Deleted and partly wiped.
                calendar.copy(colour = 1),
                calendar.copy(shown = 1),
                event.copy(calendarId = WORK),
                event.copy(title = "Standup"),
                event.copy(place = "Room 2"),
                event.copy(note = "Note"),
                event.copy(allDay = 1),
                event.copy(startDay = DAY_NOV_16),
                event.copy(endDay = DAY_NOV_16),
                event.copy(startMinute = 0),
                event.copy(endMinute = 0),
                event.copy(zone = "Asia/Tbilisi"),
                event.copy(repeat = 1),
                event.copy(every = 1),
                event.copy(weekdays = 1),
                event.copy(lastDay = 0),
                event.copy(remind1 = 0),
                event.copy(remind3 = 0),
                occurrence.copy(eventId = STANDUP_ID),
                occurrence.copy(originalDay = 1),
                occurrence.copy(cancelled = 1),
                occurrence.copy(title = "Standup"),
                occurrence.copy(startDay = 1),
                // Calendar never deletes its settings.
                everythingShown.deleted(),
            ).toTypedArray(),
        )
    }

    @Test
    fun anIdThatIsNotAVersion4UuidOrATimeOutsideItsLimitsIsRefused() {
        val wrong = listOf(
            // Of version 1, with the bits of another variant, and in upper case.
            fields(NOT_V4),
            fields("7c9e6679-7425-40de-744b-e07fc1f90ae7"),
            fields("7C9E6679-7425-40DE-944B-E07FC1F90AE7"),
            fields(ID_4).copy(createdAt = -1),
            fields(ID_4).copy(updatedAt = RecordTimes.LAST_MILLIS + 1),
            fields(ID_4).copy(deletedAt = Long.MAX_VALUE),
        )
        wrong.forEach {
            assertRefused(*encoded(work.copy(record = it), standup.copy(record = it), moved.copy(record = it), everythingShown.copy(record = it)).toTypedArray())
        }
    }

    @Test
    fun anIdTwiceInOneTypeIsRefusedAndInTwoTypesTaken() {
        // The question counted the event, and the restore would end without it.
        val twice = listOf(
            work to work.copy(name = "Home"),
            standup to CalendarRules.wiped(standup.deleted()),
            moved to moved.copy(place = ""),
            everythingShown to everythingShown.copy(showMine = 0),
        )
        twice.forEach { (one, other) ->
            val records = encoded(one, other)
            val checks = content.checker(CalendarBackupContent.DATA_VERSION)
            checks.record(records[0])
            assertThrows(UnreadableBackupException::class.java) { checks.record(records[1]) }
            assertThrows(UnreadableBackupException::class.java) { runBlocking { content.restore(ListedBackup(records)) } }
        }
        assertEquals(emptySet<Record<*>>(), database.everything())

        val same = fields(ID_4)
        restore(encoded(work.copy(record = same), standup.copy(record = same), moved.copy(record = same), everythingShown.copy(record = same)))
        assertEquals(4, database.everything().size)
    }

    @Test
    fun aFileOrAnotherDataVersionIsRefused() {
        val records = encoded(standup)
        listOf(ListedBackup(records, files = 1), ListedBackup(records, dataVersion = 0), ListedBackup(records, dataVersion = 2)).forEach {
            assertThrows(UnreadableBackupException::class.java) { runBlocking { content.restore(it) } }
        }
        assertThrows(UnreadableBackupException::class.java) { content.checker(CalendarBackupContent.DATA_VERSION).file(ID_1, 0) }
        listOf(0, 2).forEach { assertThrows(UnreadableBackupException::class.java) { content.checker(it) } }
        assertEquals(emptySet<Record<*>>(), database.everything())
    }

    private companion object {
        /** The IDs of "Work" and "Standup" in the specification's example. */
        const val WORK = "6f1c2b3a-4d5e-4f60-8a7b-9c0d1e2f3a4b"
        const val STANDUP_ID = "7c9e6679-7425-40de-944b-e07fc1f90ae7"
        val ID_1 = TestIdSource.idNumber(501)
        val ID_2 = TestIdSource.idNumber(502)
        val ID_3 = TestIdSource.idNumber(503)
        val ID_4 = TestIdSource.idNumber(504)

        /** An ID of version 1. */
        const val NOT_V4 = "7c9e6679-7425-10de-944b-e07fc1f90ae7"

        /** 16 November 2026, in days since 1970-01-01. */
        const val DAY_NOV_16 = 20_773

        /** 31 December 9999, the last day that a column holds. */
        const val LAST_DAY = 2_932_896

        const val WIPED_CALENDAR = "00 00 0000"
        const val WIPED_EVENT =
            "00000000000000000000000000000000 00 00000000 ffffffff 00000000 ffffffff 00 00 00 ffffffff 80000000 80000000 80000000 00 0000 0000 0000"
        const val WIPED_OCCURRENCE =
            "00000000000000000000000000000000 00000000 00 00 00000000 ffffffff 00000000 ffffffff 80000000 80000000 80000000 00 0000 0000 0000"
    }
}
