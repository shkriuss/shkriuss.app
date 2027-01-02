package app.shkriuss.feature.trades

import androidx.room3.withWriteTransaction
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.SyncTake
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.sync.SyncRecord
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.trades.data.FillEntity
import app.shkriuss.feature.trades.data.SettingsEntity
import app.shkriuss.feature.trades.data.TradeEntity
import java.io.File
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The records of Trades through sync (docs/apps/trades/spec.md, "What
 * syncs"): what goes out of one phone comes into another as it was, also
 * while an **Undo** is open, and the buys and sells of a deleted trade go
 * with it on every phone.
 */
@RunWith(RobolectricTestRunner::class)
class TradesSyncContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val phones = SyncPhones(temporary)
    private val clock = phones.clock

    @After
    fun close() = phones.close()

    private fun assertWiped(row: Record<*>, why: String) = when (row) {
        is TradeEntity -> assertEquals(why, TradesRules.wiped(row), row)
        is FillEntity -> assertEquals(why, TradesRules.wiped(row), row)
        else -> error("The settings have no wiped form")
    }

    /** Every phone of [on] holds the same records, and none of them holds content that is deleted. */
    private fun assertTheSame(why: String, vararg on: SyncPhone) {
        on.drop(1).forEach { assertEquals(why, on.first().records(), it.records()) }
        on.first().records().filter { it.record.isDeleted }.forEach { assertWiped(it, why) }
    }

    /** The assets and the number of buys and sells of each trade that [this] phone shows. */
    private suspend fun SyncPhone.shows(): List<Pair<String, Int>> =
        repository.journal().first().getOrThrow().trades.map { it.asset to checkNotNull(repository.findTrade(it.id)).fills.size }.sortedBy { it.first }

    // What goes, and what comes.

    @Test
    fun everyRecordComesAsItWasAndShowsAtOnce() = runBlocking {
        val phone = phones.phone()
        val id = phone.add("AAPL", BOUGHT, SOLD)
        phone.repository.changeTrade(id, TradeEdit(reason = "Earnings\n\nსწორია 😀", lesson = "Wait"))
        phone.add("BTC", buy("0.00012345", "43210.55"))
        phone.repository.setCurrency("EUR")
        val tablet = phones.phone()
        val before = tablet.pokes

        val taken = tablet.take(phone.batchNow())

        assertEquals("two trades, three buys and sells, and the settings", 6, taken.records)
        assertTheSame("as it was", phone, tablet)
        assertEquals(listOf("AAPL" to 2, "BTC" to 1), tablet.shows())
        assertEquals(phone.repository.journal().first().getOrThrow(), tablet.repository.journal().first().getOrThrow())
        assertEquals("EUR", tablet.repository.findCurrency())
        assertEquals("what sync took is not poked", before, tablet.pokes)
        assertEquals("nothing was taken away, so nothing is cut", 0, tablet.cuts)
        assertEquals("and it is not sent back", emptySet<String>(), tablet.sendsNow())
    }

    @Test
    fun buysAndSellsTypedOnTwoPhonesAllStayAndCountOnce() = runBlocking {
        val phone = phones.phone()
        val tablet = phones.phone()
        val id = phone.add("AAPL", buy("10", "100"))
        phones.exchange(phone, tablet)
        clock.advanceBy(1_000)
        phone.addFill(id, buy("5", "101"))
        clock.advanceBy(1_000)
        // The very same buy, typed on the tablet too: two records, because only the user knows whether it is one.
        tablet.addFill(id, buy("5", "101"))
        tablet.addFill(id, sell("3", "120"))

        phones.exchange(phone, tablet)
        phones.exchange(tablet, phone)

        assertTheSame("all four", phone, tablet)
        assertEquals(listOf("AAPL" to 4), phone.shows())
        assertEquals(listOf(units("3"), units("5"), units("5"), units("10")), checkNotNull(phone.repository.findTrade(id)).fills.map { it.dealing.quantity }.sorted())
    }

    /** The known limit of the specification, point 4: a buy moves its trade, so its phone's texts win. The buy stays either way. */
    @Test
    fun theLaterOfTwoWritesOfATradeWinsAndEachBuyStays() = runBlocking {
        for (buyIsLater in listOf(true, false)) {
            val phone = phones.phone()
            val tablet = phones.phone()
            val id = phone.add("AAPL", BOUGHT)
            phones.exchange(phone, tablet)
            val writes = listOf<suspend () -> Unit>(
                { phone.repository.changeTrade(id, TradeEdit(reason = "Earnings")) },
                { tablet.addFill(id, SOLD) },
            )
            for (write in if (buyIsLater) writes else writes.reversed()) {
                clock.advanceBy(1_000)
                write()
            }
            phones.exchange(phone, tablet)

            assertTheSame("buy later: $buyIsLater", phone, tablet)
            val trade = checkNotNull(phone.repository.findTrade(id))
            assertEquals(if (buyIsLater) "" else "Earnings", trade.reason)
            assertEquals(2, trade.fills.size)
        }
    }

    @Test
    fun aBuyBeforeItsTradeShowsNowhereAndThenWithIt() = runBlocking {
        val phone = phones.phone()
        val id = phone.add("AAPL", BOUGHT)
        val tablet = phones.phone()

        tablet.takeRows(phone.records().filterIsInstance<FillEntity>())
        assertEquals(emptyList<Pair<String, Int>>(), tablet.shows())
        assertEquals(0, tablet.repository.counts().fills)
        tablet.takeRows(listOf(phone.database.trade(id)))

        assertEquals(listOf("AAPL" to 1), tablet.shows())
        assertTheSame("both are here", phone, tablet)
    }

    @Test
    fun ofTwoSettingsRecordsTheLaterCountsAndWithOneTimeTheLargerId() = runBlocking {
        for (wait in listOf(1_000L, 0L)) {
            val phone = phones.phone()
            val tablet = phones.phone()
            phone.repository.setCurrency("EUR")
            clock.advanceBy(wait)
            tablet.repository.setCurrency("GEL")
            phones.exchange(phone, tablet)

            assertTheSame("after $wait ms", phone, tablet)
            assertEquals("the one of the tablet is later, or else its id is larger", "GEL", phone.repository.findCurrency())
            assertEquals("GEL", tablet.repository.findCurrency())
            // From then on both change the same record.
            clock.advanceBy(1_000)
            phone.repository.setCurrency("JPY")
            phones.exchange(phone, tablet)
            assertEquals("JPY", tablet.repository.findCurrency())
        }
    }

    // Deleting, and the Undo.

    @Test
    fun aDeletedTradeWaitsWhileItsUndoIsOpenAndThenGoesWipedWithItsBuysAndSells() = runBlocking {
        val phone = phones.phone()
        val tablet = phones.phone()
        val id = phone.add("AAPL", BOUGHT, SOLD)
        phones.exchange(phone, tablet)
        clock.advanceBy(60_000)

        val undo = checkNotNull(phone.repository.deleteTrade(id))
        assertEquals("nothing of it goes while its Undo is open", emptySet<String>(), phone.sendsNow())
        assertFalse(checkNotNull(phone.content.find(id)).wiped)
        phone.repository.wipe(undo)
        assertTrue(checkNotNull(phone.content.find(id)).wiped)
        assertEquals(undo.fillChanges.keys + id, phone.sendsNow())
        val pokes = tablet.pokes
        tablet.take(phone.batchNow())

        assertTheSame("wiped on both", phone, tablet)
        assertTrue(tablet.records().all { it.record.isDeleted })
        assertEquals("the write-ahead file still held the content: it is cut", 1, tablet.cuts)
        assertEquals(pokes, tablet.pokes)
        assertEquals("the deletions are not sent back", emptySet<String>(), tablet.sendsNow())
    }

    @Test
    fun anUndoBringsTheTradeBackAndTheOtherPhoneNeverSawItGo() = runBlocking {
        val phone = phones.phone()
        val tablet = phones.phone()
        val id = phone.add("AAPL", BOUGHT, SOLD)
        phones.exchange(phone, tablet)
        clock.advanceBy(60_000)
        val undo = checkNotNull(phone.repository.deleteTrade(id))
        phones.exchange(phone, tablet)
        assertEquals(listOf("AAPL" to 2), tablet.shows())
        clock.advanceBy(1_000)
        phone.repository.undo(undo)
        phone.repository.wipe(undo)
        phones.exchange(phone, tablet)

        assertEquals(listOf("AAPL" to 2), phone.shows())
        assertTheSame("both show it", phone, tablet)
    }

    @Test
    fun aBuyThatComesWhileTheUndoOfItsTradeIsOpenComesBackWithTheTradeOrGoesWithIt() = runBlocking {
        for (undone in listOf(true, false)) {
            val phone = phones.phone()
            val tablet = phones.phone()
            val id = phone.add("AAPL", BOUGHT)
            phones.exchange(phone, tablet)
            clock.advanceBy(1_000)
            tablet.addFill(id, SOLD)
            clock.advanceBy(1_000)
            val undo = checkNotNull(phone.repository.deleteTrade(id))
            // The delete here is later than the sell there, so the trade stays deleted, and the sell comes.
            phone.take(tablet.batchNow())
            assertEquals("nothing goes while the Undo is open", 1, phone.records().count { it is FillEntity && !it.record.isDeleted })
            clock.advanceBy(1_000)
            if (undone) phone.repository.undo(undo)
            phone.repository.wipe(undo)
            phones.exchange(phone, tablet)

            assertTheSame("undone: $undone", phone, tablet)
            assertEquals("undone: $undone", if (undone) listOf("AAPL" to 2) else emptyList(), phone.shows())
            assertEquals("undone: $undone", if (undone) 0 else 3, phone.records().count { it.record.isDeleted })
        }
    }

    @Test
    fun aBuyAddedElsewhereBeforeTheDeletionGoesWithTheTradeOnEveryPhoneInAnyOrder() = runBlocking {
        for (deletionFirst in listOf(true, false)) {
            val phone = phones.phone()
            val tablet = phones.phone()
            val third = phones.phone()
            val id = phone.add("AAPL", BOUGHT)
            phones.exchange(phone, tablet, third)
            clock.advanceBy(1_000)
            val late = tablet.addFill(id, SOLD)
            val added = tablet.batchNow()
            clock.advanceBy(1_000)
            phone.deleteForGood(id)
            val deletion = phone.batchNow()

            val (first, second) = if (deletionFirst) deletion to added else added to deletion
            third.take(first)
            val cuts = third.cuts
            third.take(second)

            val gone = third.database.fill(late)
            assertWiped(gone, "deletion first: $deletionFirst")
            val time = third.database.trade(id).record.updatedAt
            assertEquals("with the time of the trade", time to time, gone.record.updatedAt to gone.record.deletedAt)
            assertTrue("the write-ahead file may hold the sell", third.cuts > cuts)
            // When the older trade came last, the server holds it now, so the newer deletion goes there again.
            assertEquals("the deletion of the sell goes to the server", setOfNotNull(late, id.takeIf { deletionFirst }), third.sendsNow())
            phones.exchange(phone, tablet, third)
            assertTheSame("deletion first: $deletionFirst", phone, tablet, third)
            assertTrue(phone.records().all { it.record.isDeleted })
        }
    }

    /** The known limit of the specification, point 6. */
    @Test
    fun aTradeChangedElsewhereAfterItsDeletionComesBackWithOnlyWhatChangedLater() = runBlocking {
        for (withASell in listOf(true, false)) {
            val phone = phones.phone()
            val tablet = phones.phone()
            val id = phone.add("AAPL", BOUGHT)
            phones.exchange(phone, tablet)
            clock.advanceBy(1_000)
            phone.deleteForGood(id)
            clock.advanceBy(1_000)
            if (withASell) tablet.addFill(id, SOLD) else tablet.repository.changeTrade(id, TradeEdit(lesson = "Wait"))

            phones.exchange(phone, tablet)
            phone.repository.sweep()
            tablet.repository.sweep()
            phones.exchange(phone, tablet)

            assertTheSame("with a sell: $withASell", phone, tablet)
            assertEquals(listOf("AAPL" to if (withASell) 1 else 0), phone.shows())
            assertEquals("the texts came back with it", if (withASell) "" else "Wait", checkNotNull(phone.repository.findTrade(id)).lesson)
        }
    }

    @Test
    fun aLaterEditElsewhereWinsWhileAnUndoIsOpenAndTheUndoStillBringsBackTheBuys() = runBlocking {
        for (undone in listOf(true, false)) {
            val phone = phones.phone()
            val tablet = phones.phone()
            val id = phone.add("AAPL", BOUGHT, SOLD)
            phones.exchange(phone, tablet)
            clock.advanceBy(1_000)
            val undo = checkNotNull(phone.repository.deleteTrade(id))
            clock.advanceBy(1_000)
            tablet.repository.changeTrade(id, TradeEdit(lesson = "Wait"))
            phone.take(tablet.batchNow())
            assertEquals("the trade is back, its buys and sells not", listOf("AAPL" to 0), phone.shows())
            clock.advanceBy(1_000)
            if (undone) phone.repository.undo(undo)
            phone.repository.wipe(undo)
            phones.exchange(phone, tablet)

            assertTheSame("undone: $undone", phone, tablet)
            assertEquals("undone: $undone", listOf("AAPL" to if (undone) 2 else 0), tablet.shows())
            assertEquals("Wait", checkNotNull(phone.repository.findTrade(id)).lesson)
        }
    }

    @Test
    fun aBuyDeletedAndUndoneAroundASyncCountsOnce() = runBlocking {
        val phone = phones.phone()
        val tablet = phones.phone()
        val id = phone.add("AAPL", BOUGHT, SOLD)
        phones.exchange(phone, tablet)
        clock.advanceBy(1_000)
        val (bought, sell) = checkNotNull(phone.repository.findTrade(id)).fills.map { it.id }
        val undo = checkNotNull(phone.repository.deleteFill(sell))
        assertEquals("the trade goes, which the delete changed, and the sell waits", setOf(id, bought), phone.sendsNow())
        phones.exchange(phone, tablet)
        assertEquals(listOf("AAPL" to 2), tablet.shows())
        clock.advanceBy(1_000)
        phone.repository.undo(undo)
        phones.exchange(phone, tablet)

        assertEquals(listOf("AAPL" to 2), phone.shows())
        assertTheSame("the sell is back", phone, tablet)
    }

    // The write-ahead file after a page.

    @Test
    fun aCutThatFailsNeverStopsThePageAndIsTriedAgain() = runBlocking {
        val phone = phones.phone()
        val tablet = phones.phone()
        val id = phone.add("AAPL", BOUGHT)
        phones.exchange(phone, tablet)
        clock.advanceBy(1_000)
        phone.deleteForGood(id)

        tablet.cut = { false }
        assertEquals("the page is taken all the same", 2, tablet.take(phone.batchNow(), more = true).records)
        assertEquals(1, tablet.cuts)
        tablet.cut = SyncPhone.BUSY
        tablet.content.afterPage()
        assertEquals("tried again at the next page", 2, tablet.cuts)
        tablet.cut = { error("closed") }
        tablet.content.afterPage()
        assertEquals(3, tablet.cuts)
        tablet.cut = { true }
        tablet.content.afterImport()
        assertEquals(4, tablet.cuts)
        tablet.content.afterImport()
        tablet.content.afterPage()
        assertEquals("once it is cut, nothing is left to do", 4, tablet.cuts)
    }

    @Test
    fun aCancelledCutIsCancelledAndStaysDue() {
        val (phone, tablet) = runBlocking { phones.phone() to phones.phone() }
        runBlocking {
            val id = phone.add("AAPL", BOUGHT)
            phones.exchange(phone, tablet)
            clock.advanceBy(1_000)
            phone.deleteForGood(id)
            tablet.cut = { false }
            tablet.take(phone.batchNow(), more = true)
        }
        tablet.cut = { throw CancellationException("the call was cancelled") }
        assertThrows(CancellationException::class.java) { runBlocking { tablet.content.afterPage() } }
        tablet.cut = { true }
        runBlocking { tablet.content.afterPage() }
        assertEquals(3, tablet.cuts)
    }

    // What the client asks.

    @Test
    fun theChangesOfTheThreeTablesComeTheLowestNumberFirst() = runBlocking {
        val phone = phones.phone()
        val id = phone.add("AAPL", BOUGHT)
        phone.repository.setCurrency("EUR")
        val late = phone.addFill(id, SOLD)
        val first = phone.records().filterIsInstance<FillEntity>().single { it.record.id != late }.record.id
        val settings = phone.database.settings().all().single().record.id

        val all = phone.content.changesSince(0, 100)
        assertEquals("the trade moved with its second sell", listOf(first, settings, id, late), all.map { it.id })
        assertEquals(all.map { it.changeNumber }.sorted(), all.map { it.changeNumber })
        assertEquals(listOf(settings, id), phone.content.changesSince(all.first().changeNumber, 2).map { it.id })
        assertEquals(emptyList<Any>(), phone.content.changesSince(all.last().changeNumber, 2))
        assertEquals(listOf("fill", "settings", "trade", "fill"), all.map { checkNotNull(phone.content.find(it.id)).entry.type })
        assertEquals(all.map { it.changeNumber }, all.map { checkNotNull(phone.content.find(it.id)).changeNumber })
        assertNull(phone.content.find(TestIdSource.idNumber(99)))
        assertTrue("Trades wipes", phone.content.wipes)
        assertEquals(1, phone.content.dataVersion)
    }

    /** Which of two versions of one time wins, and whether a newer one gives way, is the client's to say, for each table. */
    @Test
    fun theAnswersOfTheClientDecideAsTheyAreGiven() = runBlocking {
        val content = phones.phone().content
        val fields = RecordFields(TestIdSource.idNumber(7), 100, 200, null)
        val older = fields.copy(updatedAt = 150)
        val trade = TradeEntity(fields, 0, "AAPL", "USD", "Earnings", "", 1)
        val fill = FillEntity(fields.copy(id = TestIdSource.idNumber(8)), 0, TestIdSource.idNumber(9), Side.BUY.code, 20_800, 845, units("10"), units("100"), 100)
        val settings = SettingsEntity(fields.copy(id = TestIdSource.idNumber(10)), 0, "USD")
        val versions = listOf(
            Triple(trade, trade.copy(asset = "MSFT"), trade.copy(record = older)),
            Triple(fill, fill.copy(feeMinor = 5), fill.copy(record = older.copy(id = fill.record.id))),
            Triple(settings, settings.copy(currency = "EUR"), settings.copy(record = older.copy(id = settings.record.id))),
        ).map { rows -> rows.toList().map { checkNotNull(content.read(1, TradesBackupCodec.encode(it))) } }
        for ((stored, came, old) in versions) {
            val type = stored.entry.type
            val bytes = { record: SyncRecord? -> record?.entry?.content?.toHex() }
            assertEquals(type, SyncTake.TAKEN, content.take(stored) { _, _ -> error("nothing is stored") }.answer)
            for ((order, answer) in listOf(-1 to SyncTake.STORED_WINS, 0 to SyncTake.SAME, 1 to SyncTake.TAKEN)) {
                val taken = content.take(came) { here, other ->
                    assertEquals("$type, in this order", bytes(stored) to bytes(came), bytes(here) to bytes(other))
                    order
                }
                assertEquals(type, answer, taken.answer)
                assertEquals(type, bytes(if (order > 0) came else stored), bytes(content.find(stored.entry.fields.id)))
            }
            assertEquals("$type: the older one loses", SyncTake.STORED_WINS, content.take(old) { _, _ -> error("two times") }.answer)
            val yielded = content.take(old, yields = { here -> bytes(here) == bytes(came) }) { _, _ -> error("two times") }
            assertEquals("$type: the newer one gives way", SyncTake.TAKEN, yielded.answer)
            assertEquals(type, 150L, content.find(stored.entry.fields.id)?.entry?.fields?.updatedAt)
        }
    }

    @Test
    fun tradesHasNoFiles() = runBlocking {
        val files = phones.phone().content.files
        assertFalse(files.fileKeysOnlyOnThisPhone())
        assertFalse(files.wantsStream(TestIdSource.idNumber(1)))
        val fetched = File(temporary.newFolder(), "fetched").apply { writeBytes(ByteArray(3)) }
        assertFalse(files.moveStreamIn(TestIdSource.idNumber(1), fetched))
        assertFalse("a stream that no record names is deleted", fetched.exists())
    }

    @Test
    fun aRecordThatARestoreWouldRefuseIsNotValid() = runBlocking<Unit> {
        val content = phones.phone().content
        val fields = RecordFields(TestIdSource.idNumber(7), 100, 100, null)
        val deleted = fields.copy(updatedAt = 200, deletedAt = 200)
        val trade = TradeEntity(fields, 0, "AAPL", "USD", "Earnings", "", 1)
        val fill = FillEntity(fields, 0, TestIdSource.idNumber(8), Side.BUY.code, 20_800, 845, units("10"), units("100"), 100)
        val settings = SettingsEntity(fields, 0, "USD")
        val read = { row: Record<*> -> content.read(1, TradesBackupCodec.encode(row)) }

        listOf(trade, fill, settings).forEach { row ->
            val record = checkNotNull(read(row))
            assertEquals(TradesBackupCodec.encode(row).content.toHex(), record.entry.content.toHex())
            assertEquals(row.record, record.entry.fields)
            assertFalse(record.wiped)
            assertNull("no file", record.streamLength)
            assertNull("another data version", content.read(2, TradesBackupCodec.encode(row)))
            assertNull("another data version", content.read(0, TradesBackupCodec.encode(row)))
        }
        assertEquals("a deleted trade in its wiped form", true, read(TradesRules.wiped(trade.copy(record = deleted)))?.wiped)
        assertEquals("a deleted buy in its wiped form", true, read(TradesRules.wiped(fill.copy(record = deleted)))?.wiped)
        assertEquals("a deleted one with its content is read, and is not wiped", false, read(fill.copy(record = deleted))?.wiped)
        assertNull("a trade in the wiped form that is not deleted", read(TradesRules.wiped(trade)))
        assertNull("a buy in the wiped form that is not deleted", read(TradesRules.wiped(fill)))
        assertNull("a deleted settings record", read(settings.copy(record = deleted)))
        assertNull("a currency that is not in the table", read(trade.copy(currency = "XAU")))
        assertNull("no asset", read(trade.copy(asset = "")))
        assertNull("a quantity of 0", read(fill.copy(quantity = 0)))
        assertNull("another type", content.read(1, BackupRecord("note", fields, TradesBackupCodec.encode(trade).content)))
        assertNull("another length", content.read(1, BackupRecord(FillEntity.TABLE, fields, ByteArray(46))))
        assertNotNull(read(fill.copy(price = 0)))
    }

    // Everything at once.

    /**
     * Three phones change the same trades by chance, sync by twos in any
     * order, restore each other's backups and start again. In the end each
     * record is on every phone as its latest write left it: nothing is
     * lost, comes back or is there twice.
     */
    @Test
    fun threePhonesEndWithTheLatestWriteOfEachRecord() = runBlocking {
        repeat(ROUNDS) { seed ->
            val random = Random(seed)
            val all = List(3) { phones.phone() }
            val written = mutableMapOf<String, Record<*>>()
            repeat(STEPS) {
                val phone = all.random(random)
                clock.advanceBy(random.nextLong(0, 4))
                when (random.nextInt(8)) {
                    0, 1 -> all.filter { it !== phone }.random(random).let { other -> phone.batchNow()?.let { other.take(it) } }
                    2 -> if (random.nextInt(4) == 0) phone.restoreBackupOf(all.random(random)) else phone.change(random)
                    else -> phone.change(random)
                }
                all.forEach { it.noteIn(written) }
            }
            all.forEach { phone -> phone.endUndo() }
            all.forEach { it.noteIn(written) }
            phones.exchange(*all.toTypedArray())
            // The next start of each phone.
            all.forEach { it.repository.sweep() }
            all.forEach { it.noteIn(written) }
            phones.exchange(*all.toTypedArray())
            all.forEach { it.noteIn(written) }

            assertTheSame("seed $seed", *all.toTypedArray())
            assertEquals("seed $seed", written.values.sortedBy { it.record.id }, all.first().records())
            val deleted = all.first().records().filterIsInstance<TradeEntity>().filter { it.record.isDeleted }.associate { it.record.id to it.record.updatedAt }
            all.first().records().filterIsInstance<FillEntity>().filterNot { it.record.isDeleted }.forEach { fill ->
                deleted[fill.tradeId]?.let { assertTrue("seed $seed: only a later buy outlives its trade", fill.record.updatedAt >= it) }
            }
        }
    }

    /** Keeps in [written] the latest state of each record that this phone holds. Once a record is deleted, its wiped form stands for it. */
    private fun SyncPhone.noteIn(written: MutableMap<String, Record<*>>) = records().forEach { row ->
        val now = when {
            row is TradeEntity && row.record.isDeleted -> TradesRules.wiped(row)
            row is FillEntity && row.record.isDeleted -> TradesRules.wiped(row)
            else -> row
        }
        val before = written[row.record.id]
        if (before == null || now.record.updatedAt > before.record.updatedAt) written[row.record.id] = now
    }

    private val openUndo = mutableMapOf<SyncPhone, Undo>()

    private suspend fun SyncPhone.endUndo() = openUndo.remove(this)?.let { repository.wipe(it) }

    /** What a user does on this phone, by chance. One delete at a time can be undone, as the one snackbar has it. */
    private suspend fun SyncPhone.change(random: Random) {
        val trade = repository.journal().first().getOrThrow().trades.map { it.id }.sorted().randomOrNull(random)
        val fill = trade?.let { repository.findTrade(it) }?.fills.orEmpty().map { it.id }.sorted().randomOrNull(random)
        val content = buy("${random.nextInt(1, 9)}", "${random.nextInt(0, 9)}")
        when (random.nextInt(9)) {
            0 -> add("New ${random.nextInt(100)}", content)
            1 -> trade?.let { addFill(it, content) }
            2 -> fill?.let { repository.changeFill(it, FillEdit(dealing = content.dealing)) }
            3 -> if (fill != null) deleted { repository.deleteFill(fill) }
            4 -> if (trade != null) deleted { repository.deleteTrade(trade) }
            5 -> trade?.let { repository.changeTrade(it, TradeEdit(lesson = "Lesson ${random.nextInt(100)}")) }
            6 -> repository.setCurrency(listOf("USD", "EUR", "GEL").random(random))
            7 -> openUndo[this]?.let { repository.undo(it) }
            else -> endUndo()
        }
    }

    private suspend fun SyncPhone.deleted(delete: suspend () -> Undo?) {
        endUndo()
        delete()?.let { openUndo[this] = it }
    }

    /** A backup ends the Undo of its phone, and after a restore comes the sweep, which leaves an open Undo. */
    private suspend fun SyncPhone.restoreBackupOf(other: SyncPhone) {
        other.endUndo()
        other.repository.sweep()
        val backup = TradesBackupContent(other.database, clock, other.ids, afterRestore = {}).listed()
        TradesBackupContent(database, clock, ids, afterRestore = { repository.sweep(openUndo[this]?.ids.orEmpty()) }).restore(ListedBackup(backup))
    }

    /** Takes [rows], as they came from another phone, as one page. */
    private suspend fun SyncPhone.takeRows(rows: List<Record<*>>) = database.withWriteTransaction {
        rows.forEach { row -> content.take(checkNotNull(content.read(1, TradesBackupCodec.encode(row)))) { _, _ -> 0 } }
    }

    private companion object {
        const val ROUNDS = 12
        const val STEPS = 60
    }
}
