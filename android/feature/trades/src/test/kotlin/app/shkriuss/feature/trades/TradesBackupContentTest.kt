package app.shkriuss.feature.trades

import android.database.SQLException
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
import app.shkriuss.feature.trades.data.FillEntity
import app.shkriuss.feature.trades.data.SettingsEntity
import app.shkriuss.feature.trades.data.TradeEntity
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The records of Trades in a backup (docs/apps/trades/spec.md, "Backup
 * contents"): the bytes of the example there and of the wiped forms, the
 * list of every record, a restore by the rule "the newest edit wins", what
 * a restore refuses, and a restore that stops on the way. How they get
 * into a file and out of it is tested in `core/backup`, and with Trades'
 * own parts in [TradesBackupTest].
 */
@RunWith(RobolectricTestRunner::class)
class TradesBackupContentTest {
    private val phone = TradesParts()
    private val database get() = phone.database
    private val repository get() = phone.repository
    private val content = phone.backupContent()

    @After
    fun close() = phone.close()

    /** The trade of the specification's example. */
    private val aapl = TradeEntity(fieldsOf(AAPL), 0, "AAPL", "USD", "Strong quarter", "", fillChanges = 2)

    private val bought = FillEntity(fieldsOf(ID_1), 0, AAPL, side = 0, NOV_12, minuteOfDay = 845, units("10"), units("100"), feeMinor = 100)
    private val sold = FillEntity(fieldsOf(ID_2), 0, AAPL, side = 1, DEC_16, minuteOfDay = 630, units("10"), units("112.25"), feeMinor = 100)
    private val usd = SettingsEntity(fieldsOf(ID_3), 0, "USD")

    /** One record of each type, as the example of the specification has them. */
    private val example = listOf(aapl, bought, sold, usd)

    private fun RecordFields.deleted(at: Long = 3_000) = copy(updatedAt = at, deletedAt = at)

    private fun <T : Record<T>> T.deleted(at: Long = 3_000): T = withRecord(record.deleted(at), 0)

    private fun encoded(vararg rows: Record<*>): List<BackupRecord> = rows.map(TradesBackupCodec::encode)

    private fun BackupRecord.with(content: ByteArray) = BackupRecord(type, fields, content)

    /** Checks and restores [records], as Trades does one after the other: what the check takes, the restore takes. */
    private fun restore(records: List<BackupRecord>, into: TradesBackupContent = content) = runBlocking {
        into.checker(TradesBackupContent.DATA_VERSION).let { checks ->
            records.forEach(checks::record)
            checks.end()
        }
        into.restore(ListedBackup(records))
    }

    /** The check and the restore each refuse [records], after a good record that must not stay either. */
    private fun assertRefused(vararg records: BackupRecord) {
        val good = TradesBackupCodec.encode(TradeEntity(fieldsOf(TestIdSource.idNumber(999)), 0, "Good", "USD", "", "", 0))
        val before = database.everything()
        records.forEach { record ->
            val name = "${record.type} ${record.fields.id} ${record.content.toHex()}"
            assertThrows("The check took $name", UnreadableBackupException::class.java) {
                content.checker(TradesBackupContent.DATA_VERSION).record(record)
            }
            assertThrows("The restore took $name", UnreadableBackupException::class.java) {
                runBlocking { content.restore(ListedBackup(listOf(good, record))) }
            }
            assertEquals("Something changed after $name", before, database.everything())
        }
    }

    // The bytes.

    @Test
    fun theExampleOfTheSpecificationIsItsBytes() {
        val bytes = listOf(
            "555344 00000002 0004 4141504c 000e 5374726f6e672071756172746572 0000",
            "3e8b1f5c7a2d4c619b0e5d4f6a7c8b92 00 00005121 034d 000000003b9aca00 00000002540be400 0000000000000064",
            "3e8b1f5c7a2d4c619b0e5d4f6a7c8b92 01 00005143 0276 000000003b9aca00 000000029d0fe840 0000000000000064",
            "555344",
        )
        val types = listOf("trade", "fill", "fill", "settings")

        assertEquals(bytes.map { it.replace(" ", "") }, example.map { TradesBackupCodec.encode(it).content.toHex() })
        assertEquals(types, example.map { TradesBackupCodec.encode(it).type })
        assertEquals(example.map { it.record }, example.map { TradesBackupCodec.encode(it).fields })
        // The other way, from the bytes of the specification and not from what this app wrote.
        val read = example.indices.map { TradesBackupCodec.decode(BackupRecord(types[it], example[it].record, bytes[it].fromHex())) }
        assertEquals(example, read)
    }

    @Test
    fun theWipedFormsAreZerosAndGoBothWays() {
        val trade = TradesRules.wiped(aapl.deleted())
        val fill = TradesRules.wiped(sold.deleted())

        assertEquals("00".repeat(13), TradesBackupCodec.encode(trade).content.toHex())
        assertEquals(AAPL.replace("-", "") + "00".repeat(31), TradesBackupCodec.encode(fill).content.toHex())
        listOf(trade, fill).forEach { assertEquals(it, TradesBackupCodec.decode(TradesBackupCodec.encode(it))) }
    }

    @Test
    fun theLongestTextsAndTheLargestNumbersGoBothWays() {
        // One bell is four bytes in UTF-8 and two in the memory of the app.
        val longest = aapl.copy(asset = "🔔".repeat(40), reason = "🔔".repeat(2_000), lesson = "🔔".repeat(2_000), fillChanges = Int.MAX_VALUE)
        val record = TradesBackupCodec.encode(longest)
        assertEquals(13 + 160 + 8_000 + 8_000, record.content.size)
        assertEquals("555344 7fffffff 00a0 f09f9494".replace(" ", ""), record.content.copyOf(13).toHex())
        assertEquals(longest, TradesBackupCodec.decode(record))

        listOf(
            bought.copy(day = 0, minuteOfDay = 0, quantity = 1, price = 0, feeMinor = 0),
            bought.copy(day = 47_846, minuteOfDay = 1_439, feeMinor = 999_999_999_999),
            // The most of each, and exactly the most that both are worth: 999,999,999,999.
            bought.copy(quantity = units("9999999999.99999999"), price = units("99")),
            bought.copy(quantity = units("99"), price = units("9999999999.99999999")),
            bought.copy(quantity = units("999999"), price = units("1000001")),
        ).forEach { assertEquals(it, TradesBackupCodec.decode(TradesBackupCodec.encode(it))) }
    }

    @Test
    fun aTextOfManyLinesAndScriptsKeepsEachCharacter() {
        val written = aapl.copy(asset = "საქართველოს ბანკი", reason = "First line\n\n  third, \"quoted\"", lesson = "Ω≈ç√ 株式 👩‍💻")
        assertEquals(written, TradesBackupCodec.decode(TradesBackupCodec.encode(written)))
    }

    // Writing.

    @Test
    fun theListHasEveryRecordOnceAndDeletedOnesOnlyWiped() = runBlocking {
        val kept = phone.add("AAPL", BOUGHT, SOLD, reason = "Strong quarter")
        val gone = phone.add("MSFT", BOUGHT)
        repository.deleteTrade(gone)
        repository.deleteFill(phone.fillIds(kept).last())
        repository.setCurrency("EUR")
        repository.sweep()

        val sink = ListingSink()
        content.list(sink)

        assertEquals(listOf("trade", "trade", "fill", "fill", "fill", "settings"), sink.records.map { it.type })
        assertEquals("Trades has no files to leave out", listOf(0L), sink.leftOut)
        assertEquals(database.everything(), sink.records.map(TradesBackupCodec::decode).toSet())
        val deleted = sink.records.filter { it.fields.deletedAt != null }
        assertEquals(3, deleted.size)
        assertTrue(deleted.filter { it.type == "trade" }.all { it.content.toHex() == "00".repeat(13) })
        assertTrue(deleted.filter { it.type == "fill" }.all { it.content.toHex().drop(32) == "00".repeat(31) })
        assertEquals(1, content.dataVersion)
    }

    @Test
    fun aDeletedRecordThatIsNotWipedStopsTheListBeforeItsFirstRecord() = runBlocking {
        val id = phone.add("AAPL", BOUGHT, SOLD)
        val sink = ListingSink()

        repository.deleteFill(phone.fillIds(id).first())
        assertThrows("a buy", NotWipedException::class.java) { runBlocking { content.list(sink) } }
        repository.sweep()
        assertEquals(3, content.listed().size)

        // Only the trade: its buys and sells are wiped, or never came.
        phone.database.take(TradeEntity(fieldsOf(AAPL).deleted(), 0, "MSFT", "USD", "", "", 1))
        assertThrows("a trade", NotWipedException::class.java) { runBlocking { content.list(sink) } }
        assertEquals(emptyList<BackupRecord>(), sink.records)
        repository.sweep()
        assertEquals(4, content.listed().size)
    }

    /** The look for what is not wiped is in the read that gives the records. An earlier look would miss this deletion. */
    @Test
    fun aRecordDeletedRightBeforeTheRecordsAreReadStopsTheList() {
        val driver = BeforeATransaction()
        val other = memoryDatabase(driver)
        try {
            other.take(aapl)
            driver.next = { it.execSQL("UPDATE trade SET deletedAt = updatedAt") }
            assertThrows(NotWipedException::class.java) { TradesBackupContent(other, phone.clock, phone.ids) {}.listed() }
            assertNull("the deletion came", driver.next)
        } finally {
            other.close()
        }
    }

    @Test
    fun manyRecordsAreListedAPageAtATimeEachOnce() {
        val page = TradesBackupContent.RECORDS_AT_A_TIME
        // Two full pages and one more, then exactly one full page: the end of a full page is no end.
        keep(trades = 2 * page + 1, fills = page)

        val records = content.listed()

        assertEquals((1..2 * page + 1).map { it.toLong() }, records.filter { it.type == "trade" }.map { it.numberOfItsId() })
        assertEquals((1..page).map { it.toLong() }, records.filter { it.type == "fill" }.map { it.numberOfItsId() })
    }

    private fun BackupRecord.numberOfItsId() = fields.id.takeLast(12).toLong(16)

    /** Stores that many trades, and buys of the first one, each in one statement, with change numbers from 1 on. */
    private fun keep(trades: Int, fills: Int) = database.sql(
        "WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < $trades) " +
            "INSERT INTO trade (changeNumber, asset, currency, reason, lesson, fillChanges, id, createdAt, updatedAt, deletedAt) " +
            "SELECT x, 'AAPL', 'USD', '', '', 1, printf('00000000-0000-4000-8000-%012x', x), 1, 1, NULL FROM n",
        "WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < $fills) " +
            "INSERT INTO fill (changeNumber, tradeId, side, day, minuteOfDay, quantity, price, feeMinor, id, createdAt, updatedAt, deletedAt) " +
            "SELECT x, '${TestIdSource.idNumber(1)}', 0, 20000, 0, 1, 1, 0, printf('00000000-0000-4000-8000-%012x', x), 1, 1, NULL FROM n",
    )

    // Restoring.

    @Test
    fun aRestoreIntoAnEmptyAppGivesExactlyWhatWasThere() = runBlocking {
        val aapl = phone.add("AAPL", BOUGHT, SOLD, reason = "Strong quarter")
        val coin = phone.add("BTC", buy("0.12345678", "61234.56789012"), currency = "EUR")
        repository.changeTrade(aapl, TradeEdit(lesson = "Hold longer"))
        repository.deleteTrade(phone.add("MSFT", BOUGHT))
        repository.setCurrency("GEL")
        repository.sweep()
        val other = TradesParts(IdSource.RandomUuid)
        try {
            restore(content.listed(), into = other.backupContent())

            assertEquals(database.everything(), other.database.everything())
            assertEquals(repository.findTrade(aapl), other.find(aapl))
            assertEquals(repository.findTrade(coin), other.find(coin))
            assertEquals("GEL", other.repository.findCurrency())
        } finally {
            other.close()
        }
    }

    @Test
    fun theSameBackupAgainWritesNothing() {
        restore(encoded(*example.toTypedArray()))
        val numbers = listOf(database.trades().all().map { it.changeNumber }, database.fills().all().map { it.changeNumber })
        val once = database.everything()

        restore(encoded(*example.toTypedArray()))

        assertEquals(once, database.everything())
        assertEquals(numbers, listOf(database.trades().all().map { it.changeNumber }, database.fills().all().map { it.changeNumber }))
    }

    @Test
    fun theNewerEditWinsAndTheStoredOneWinsATie() = runBlocking {
        example.forEach { restore(encoded(it)) }
        val later = aapl.record.changed(later = 1)

        restore(encoded(aapl.copy(record = later, asset = "Newer in the backup")))
        assertEquals("Newer in the backup", database.trade(AAPL).asset)
        restore(encoded(aapl.copy(record = later, asset = "At the same time")))
        assertEquals("Newer in the backup", database.trade(AAPL).asset)
        restore(encoded(aapl))
        assertEquals("the older one of the backup", "Newer in the backup", database.trade(AAPL).asset)
    }

    @Test
    fun aDeletionAfterTheBackupStaysAndADeletionInTheBackupComes() = runBlocking {
        val id = phone.add("AAPL", BOUGHT, SOLD)
        val backup = content.listed()
        phone.clock.advanceBy(60_000)
        repository.deleteTrade(id)
        repository.sweep()
        val gone = database.everything()

        restore(backup)
        assertEquals("the deletion is the newer edit", gone, database.everything())

        val other = TradesParts(IdSource.RandomUuid)
        try {
            restore(backup, into = other.backupContent())
            assertNotNull(other.find(id))
            restore(content.listed(), into = other.backupContent())
            assertNull(other.find(id))
            assertEquals(gone, other.database.everything())
        } finally {
            other.close()
        }
    }

    @Test
    fun aBuyWithoutItsTradeIsTakenAndShowsOnceTheTradeComes() = runBlocking {
        restore(encoded(bought))
        assertNull(repository.findTrade(AAPL))
        assertEquals(setOf(bought), database.everything())

        restore(encoded(aapl))
        assertEquals(1, checkNotNull(repository.findTrade(AAPL)).fills.size)
    }

    /** The sweep after a restore ("Deleting and the wipe", point 5). */
    @Test
    fun afterARestoreWhatIsDeletedIsWipedAndTheOlderBuysOfADeletedTradeGoWithIt() = runBlocking {
        // Made outside Trades: a deleted trade that still has its content. It is within the limits, so it is taken.
        restore(encoded(aapl.deleted(at = 5_000), bought, sold.copy(record = fieldsOf(ID_2).copy(updatedAt = 5_001))))

        val trade = database.trade(AAPL)
        assertTrue(trade.record.isDeleted)
        assertEquals("the trade is wiped", TradesRules.wiped(trade), trade)
        val older = database.fill(ID_1)
        assertEquals("the older buy goes at the trade's time", 5_000L, older.record.deletedAt)
        assertEquals("and is wiped", TradesRules.wiped(older), older)
        assertNull("the later sell stays", database.fill(ID_2).record.deletedAt)
    }

    /** In one transaction: nothing of a backup stays when the storage refuses a record of it, whichever it is. */
    @Test
    fun aRestoreThatTheStorageRefusesOnTheWayChangesNothing() = runBlocking {
        phone.add("MSFT", BOUGHT)
        val before = database.everything()
        listOf("trade", "fill", "settings").forEach { table ->
            database.refuseWrites(table)
            assertThrows(table, SQLException::class.java) { runBlocking { content.restore(ListedBackup(encoded(*example.toTypedArray()))) } }
            database.acceptWrites(table)
            assertEquals(table, before, database.everything())
        }

        restore(encoded(*example.toTypedArray()))
        assertEquals("the next restore takes it all", before + example, database.everything())
    }

    /** As when the backup cannot be read any further, or Trades is stopped. */
    @Test
    fun aRestoreThatStopsAtAnyRecordChangesNothingAndDoesNotSweep() {
        val undone = runBlocking {
            val id = phone.add("MSFT", BOUGHT)
            repository.deleteTrade(id)
            id
        }
        val before = database.everything()
        example.indices.forEach { stop ->
            val backup = ListedBackup(encoded(*example.toTypedArray()), before = { if (it == stop) throw IOException("stopped") })
            assertThrows(IOException::class.java) { runBlocking { content.restore(backup) } }
            assertEquals("stopped before record $stop", before, database.everything())
        }
        assertEquals("the deleted trade still waits for its Undo", "MSFT", database.trade(undone).asset)
    }

    // What a restore refuses.

    @Test
    fun anotherTypeOrAnotherLengthIsRefused() {
        val records = encoded(aapl, bought, usd)
        records.forEach { record ->
            val bytes = record.content
            assertRefused(
                BackupRecord("note", record.fields, bytes),
                BackupRecord(record.type.uppercase(), record.fields, bytes),
                record.with(bytes + 0),
                record.with(bytes.copyOf(bytes.size - 1)),
                record.with(ByteArray(0)),
                record.with(bytes.copyOf(2)),
            )
        }
        // A record of one type with the bytes of another.
        assertRefused(BackupRecord("fill", aapl.record, records[0].content), BackupRecord("trade", usd.record, records[2].content))
        // The length of each text says one byte more or less than there is.
        val trade = records[0].content
        listOf(8 to 5, 8 to 3, 14 to 15, 14 to 13, 30 to 1).forEach { (at, length) ->
            assertRefused(records[0].with(trade.copyOf().also { it[at] = length.toByte() }))
        }
        // Lengths of 65,535, which no signed number of two bytes can hold.
        assertRefused(records[0].with("555344 00000002 ffff 4141504c".fromHex()))
    }

    @Test
    fun aTextThatIsNotUtf8IsRefused() {
        val record = TradesBackupCodec.encode(aapl)
        // A lone second byte, a byte that UTF-8 never has, half of a pair, a zero in two bytes, and a character cut off.
        listOf("80", "ff", "eda080", "c080", "e282").forEach { bad ->
            val length = "%04x".format(bad.length / 2)
            assertRefused(
                record.with("555344 00000002 $length $bad 0000 0000".fromHex()),
                record.with("555344 00000002 0001 41 $length $bad 0000".fromHex()),
                record.with("555344 00000002 0001 41 0000 $length $bad".fromHex()),
            )
        }
    }

    @Test
    fun anyValueOutsideItsLimitsIsRefused() {
        val notV4 = "0f8fad5b-d9cb-169f-a165-70867728950e"
        val rows = listOf(
            aapl.copy(asset = ""),
            aapl.copy(asset = " AAPL"),
            aapl.copy(asset = "Two\nlines"),
            aapl.copy(asset = "x".repeat(41)),
            aapl.copy(reason = "x".repeat(2_001)),
            aapl.copy(reason = "ends in a space "),
            aapl.copy(reason = "one\r\ntwo"),
            aapl.copy(lesson = "x".repeat(2_001)),
            aapl.copy(lesson = "\u0007"),
            aapl.copy(currency = "XXX"),
            aapl.copy(currency = "usd"),
            aapl.copy(currency = ""),
            aapl.copy(fillChanges = -1),
            bought.copy(tradeId = notV4),
            bought.copy(side = 2),
            bought.copy(side = 255),
            bought.copy(day = -1),
            bought.copy(day = 47_847),
            bought.copy(minuteOfDay = 1_440),
            bought.copy(minuteOfDay = 65_535),
            bought.copy(quantity = 0),
            bought.copy(quantity = -1),
            bought.copy(quantity = 1_000_000_000_000_000_000, price = 0),
            bought.copy(price = -1),
            bought.copy(price = 1_000_000_000_000_000_000, quantity = 1),
            bought.copy(feeMinor = -1),
            bought.copy(feeMinor = 1_000_000_000_000),
            // Each is within its own limit, and together they are worth 1,000,000,000,000: one unit too much.
            bought.copy(quantity = units("1000000"), price = units("1000000")),
            usd.copy(currency = "XXX"),
            usd.copy(currency = ""),
        )
        assertRefused(*encoded(*rows.toTypedArray()).toTypedArray())
        // Three bytes that are no letters: of two of UTF-8 and one more, and a letter with zeros.
        listOf("c3a94c", "550000").forEach { code ->
            assertRefused(
                BackupRecord("trade", aapl.record, "$code 00000002 0004 4141504c 0000 0000".fromHex()),
                BackupRecord("settings", usd.record, code.fromHex()),
            )
        }
    }

    @Test
    fun aWipedFormThatIsNotDeletedOrNotWholeIsRefused() {
        val trade = TradesRules.wiped(aapl.deleted())
        val fill = TradesRules.wiped(bought.deleted())
        val rows = listOf(
            // Wiped and not deleted.
            TradesRules.wiped(aapl),
            TradesRules.wiped(bought),
            // Deleted and partly wiped.
            trade.copy(currency = "USD"),
            trade.copy(reason = "Strong quarter"),
            trade.copy(lesson = "Hold longer"),
            trade.copy(fillChanges = 1),
            fill.copy(side = 1),
            fill.copy(day = NOV_12),
            fill.copy(minuteOfDay = 1),
            fill.copy(price = 1),
            fill.copy(feeMinor = 1),
            // A wiped buy still names a trade.
            fill.copy(tradeId = "00000000-0000-0000-0000-000000000000"),
            // Trades never deletes its settings.
            usd.deleted(),
        )
        assertRefused(*encoded(*rows.toTypedArray()).toTypedArray())
    }

    @Test
    fun anIdThatIsNotAVersion4UuidOrATimeOutsideItsLimitsIsRefused() {
        val fields = listOf(
            // Of version 1, with the bits of another variant, and in upper case.
            fieldsOf("0f8fad5b-d9cb-169f-a165-70867728950e"),
            fieldsOf("0f8fad5b-d9cb-469f-7165-70867728950e"),
            fieldsOf("0F8FAD5B-D9CB-469F-A165-70867728950E"),
            fieldsOf(AAPL).copy(createdAt = -1),
            fieldsOf(AAPL).copy(updatedAt = RecordTimes.LAST_MILLIS + 1),
            fieldsOf(AAPL).copy(deletedAt = Long.MAX_VALUE),
        )
        fields.forEach { assertRefused(*encoded(aapl.copy(record = it), bought.copy(record = it), usd.copy(record = it)).toTypedArray()) }
    }

    @Test
    fun anIdTwiceInOneTypeIsRefusedAndInTwoTypesTaken() {
        // The question counted the trade, and the restore would end without it.
        val twice = listOf(aapl to TradesRules.wiped(aapl.deleted()), bought to bought.copy(feeMinor = 0), usd to usd.copy(currency = "EUR"))
        twice.forEach { (one, other) ->
            val records = encoded(one, other)
            val checks = content.checker(TradesBackupContent.DATA_VERSION)
            checks.record(records[0])
            assertThrows(UnreadableBackupException::class.java) { checks.record(records[1]) }
            assertThrows(UnreadableBackupException::class.java) { runBlocking { content.restore(ListedBackup(records)) } }
        }
        assertEquals(emptySet<Record<*>>(), database.everything())

        val same = fieldsOf(AAPL)
        restore(encoded(aapl, bought.copy(record = same), usd.copy(record = same)))
        assertEquals(3, database.everything().size)
    }

    @Test
    fun aFileOrAnotherDataVersionIsRefused() {
        val records = encoded(aapl)
        listOf(ListedBackup(records, files = 1), ListedBackup(records, dataVersion = 0), ListedBackup(records, dataVersion = 2)).forEach {
            assertThrows(UnreadableBackupException::class.java) { runBlocking { content.restore(it) } }
        }
        assertThrows(UnreadableBackupException::class.java) { content.checker(TradesBackupContent.DATA_VERSION).file(AAPL, 0) }
        listOf(0, 2).forEach { assertThrows(UnreadableBackupException::class.java) { content.checker(it) } }
        assertEquals(emptySet<Record<*>>(), database.everything())
    }

    private companion object {
        /** The ID of "AAPL" in the specification's example. */
        const val AAPL = "3e8b1f5c-7a2d-4c61-9b0e-5d4f6a7c8b92"
        val ID_1 = TestIdSource.idNumber(501)
        val ID_2 = TestIdSource.idNumber(502)
        val ID_3 = TestIdSource.idNumber(503)

        /** 12 November and 16 December 2026, in days since 1970-01-01. */
        const val NOV_12 = 20_769
        const val DEC_16 = 20_803
    }
}
