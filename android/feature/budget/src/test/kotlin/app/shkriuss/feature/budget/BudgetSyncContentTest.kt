package app.shkriuss.feature.budget

import android.database.SQLException
import androidx.room3.withWriteTransaction
import app.shkriuss.core.backup.BackupRecord
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.sync.CourierCall
import app.shkriuss.core.sync.ExportRequest
import app.shkriuss.core.sync.ExportResult
import app.shkriuss.core.sync.ImportResult
import app.shkriuss.core.sync.SyncClient
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.sync.SyncKeys
import app.shkriuss.feature.budget.data.BudgetDatabase
import app.shkriuss.feature.budget.data.CategoryEntity
import app.shkriuss.feature.budget.data.EntryEntity
import app.shkriuss.feature.budget.data.MonthLimitEntity
import app.shkriuss.feature.budget.data.SettingsEntity
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.util.Locale
import java.util.UUID
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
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
 * Budget's records through sync (docs/apps/budget/spec.md, "Sync"): what
 * goes out of one phone comes into another as it was, through
 * `core/sync-client`. A deleted record goes only once it is wiped, and
 * the phone that takes it holds no content of it. The Sync app and the
 * server are left out: a batch of one phone becomes the page of the
 * other, byte for byte as the server would hand it over.
 */
@RunWith(RobolectricTestRunner::class)
class BudgetSyncContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val clock = clockAt()
    private val random = Random(7)
    private val server = SyncId(random.nextBytes(16))
    private val epoch = SyncId(random.nextBytes(16))
    private val databases = mutableListOf<BudgetDatabase>()
    private var phones = 0

    @After
    fun closeDatabases() = databases.forEach { it.close() }

    /** One phone with Budget: its database, its repository, its sync, and how often each wrote a poke or a checkpoint. */
    private inner class Phone(crypto: ShkCrypto) {
        val database = memoryDatabase().also { databases += it }

        /** Each phone hands out IDs of its own, as random IDs are. */
        private val number = ++phones
        private var handedOut = 0L
        val ids = IdSource { "%08x-0000-4000-8000-%012x".format(number, ++handedOut) }

        /** The writes of Budget's own that would poke the Sync app. */
        var pokes = 0

        /**
         * The checkpoints of the write-ahead file. While [checkpointCannotFinish]
         * is true, each one cannot finish, as when a read stays open; while
         * [checkpointFails] is true, each one fails as SQLite would.
         */
        var checkpoints = 0
        var checkpointCannotFinish = false
        var checkpointFails = false
        val repository = BudgetRepository(
            database,
            clock,
            ids,
            checkpoint = {
                checkpoints++
                if (checkpointFails) throw SQLException("busy")
                !checkpointCannotFinish
            },
            changed = { pokes++ },
            defaultCurrency = { "GEL" },
        )

        /** While not null, the checkpoint after a page throws it before it reaches the repository. */
        var checkpointThrows: Exception? = null

        /** As in BudgetServices: the repository checkpoints after a page that took a deletion. */
        val content = BudgetSyncContent(database, clock, ids) {
            checkpointThrows?.let { throw it }
            repository.checkpointAfterSync()
        }
        val client = SyncClient(database, content, SyncKeys.ofSealer(crypto.records), clock, temporary.newFolder())
        val call = CourierCall(1, server, epoch, SyncId(random.nextBytes(16)), crypto.records.keyIds().current)

        /** How far this phone has fetched: the number of the last record of the last page. */
        var cursor = 0L

        /** Every stored record, deleted ones too, with its fields and content, in one order on every phone. */
        suspend fun records(): List<String> =
            database.categories().every().map { "${it.record} ${it.kind} ${it.name}" }.sorted() +
                database.entries().every().map {
                    "${it.record} ${it.kind} ${it.amountMinor} ${it.currency} ${it.categoryId} ${it.day} ${it.note}"
                }.sorted() +
                database.limits().every().map { "${it.record} ${it.categoryId} ${it.fromMonth} ${it.amountMinor} ${it.currency}" }.sorted() +
                database.settings().every().map { "${it.record} ${it.currency}" }.sorted()

        /** Takes [batch] of another phone as the next page from the server, with [more] pages after it or not. */
        suspend fun take(batch: ByteArray, more: Boolean = false): ImportResult {
            val (page, through) = pageOf(batch, cursor, more)
            return client.import(call, page).also { if (it is ImportResult.Taken) cursor = through }
        }

        /** Takes [row], as it came from another phone, in a transaction of its own, as one page of one record. */
        suspend fun takeOne(row: Record<*>) {
            database.withWriteTransaction { content.take(checkNotNull(content.read(1, BudgetBackupCodec.encode(row)))) { _, _ -> 0 } }
        }

        /** True if this phone has nothing to send now. */
        suspend fun nothingToSend(): Boolean =
            client.export(call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288)) == ExportResult.NothingToSend

        /** The number of the last change on this phone: it moves with each record written, also one from sync. */
        suspend fun lastChange(): Long = content.changesSince(0, Int.MAX_VALUE).last().changeNumber

        /** What Month shows of [month] on this phone now. */
        suspend fun month(month: Int = DECEMBER): MonthRecords = repository.month(month).first().getOrThrow()
    }

    private val recoveryKey by lazy { SoftwareKeysApp(temporary.newFolder(), BudgetServices.APP_NAME).crypto.setup.createRecoveryKey() }

    private fun phone(): Phone {
        val crypto = SoftwareKeysApp(temporary.newFolder(), BudgetServices.APP_NAME).crypto
        crypto.setup.storeDerivedKeys(recoveryKey)
        return Phone(crypto)
    }

    /** A phone with sync on, whose first comparison of everything is over, so what it writes now is ordinary. */
    private suspend fun syncingPhone(): Phone = phone().also {
        it.client.setOn(true)
        it.client.status(it.call)
    }

    /** What [phone] sends now. */
    private suspend fun batchOf(phone: Phone): ByteArray {
        val batch = phone.client.export(phone.call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288))
        assertTrue(batch is ExportResult.Batch)
        return (batch as ExportResult.Batch).bytes
    }

    /**
     * What each phone has to send goes to the other, [first] sending first,
     * a few times. No server confirms a batch here, so it goes again; a
     * record that the other phone has already writes nothing there.
     */
    private suspend fun exchange(first: Phone, second: Phone) = repeat(3) {
        for ((from, to) in listOf(first to second, second to first)) {
            val sent = from.client.export(from.call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288))
            if (sent is ExportResult.Batch) to.take(sent.bytes)
        }
    }

    /** The `id` of each record in [batch], in its order. */
    private fun idsIn(batch: ByteArray): List<String> {
        var at = 54
        return List(recordsIn(batch)) {
            val id = ByteBuffer.wrap(batch, at, 16)
            at += 20 + ByteBuffer.wrap(batch, at + 16, 4).int
            UUID(id.long, id.long).toString()
        }
    }

    /** The `id` of each record that [this] phone sends now, none when it has nothing to send. */
    private suspend fun Phone.sendsNow(): List<String> =
        when (val sent = client.export(call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288))) {
            is ExportResult.Batch -> idsIn(sent.bytes)
            else -> emptyList()
        }

    /** The number of records in [batch]. */
    private fun recordsIn(batch: ByteArray): Int = ByteBuffer.wrap(batch, 50, 4).int

    /**
     * The page the server gives for [batch] after [since]: the batch's
     * records numbered on from it, and its Through. [more] says that more
     * pages wait.
     */
    private fun pageOf(batch: ByteArray, since: Long, more: Boolean = false): Pair<ByteArray, Long> {
        val records = recordsIn(batch)
        val through = since + records
        val out = ByteArrayOutputStream()
        val head = ByteBuffer.allocate(1 + 16 + 8 + 8 + 1 + 4)
        head.put(0).put(epoch.toBytes()).putLong(since).putLong(through).put(if (more) 1 else 0).putInt(records)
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

    private suspend fun Phone.food(): Category = checkNotNull(repository.addCategory("Food", Kind.SPENDING))

    private suspend fun Phone.lunch(categoryId: String, note: String = "Lunch"): Entry =
        checkNotNull(repository.addEntry(NewEntry(Kind.SPENDING, gel(1_250), categoryId, DEC_16, note)))

    @Test
    fun everyRecordComesToAnotherPhoneAsItWasAndShowsThereAtOnce() = runBlocking<Unit> {
        val phone = syncingPhone()
        val food = phone.food()
        val lunch = phone.lunch(food.id)
        val salary = checkNotNull(phone.repository.addCategory("Salary", Kind.INCOME))
        checkNotNull(phone.repository.addEntry(NewEntry(Kind.INCOME, usd(300_000), salary.id, DEC_16, "")))
        assertEquals(Written.WRITTEN, phone.repository.setLimit(food.id, DECEMBER, gel(50_000)))
        assertEquals(Written.WRITTEN, phone.repository.setCurrency("USD"))
        val batch = batchOf(phone)
        assertEquals(6, recordsIn(batch))

        val tablet = phone()
        tablet.client.setOn(true)
        val taken = tablet.take(batch)

        assertEquals(6, (taken as ImportResult.Taken).records)
        assertEquals(phone.records(), tablet.records())
        val month = tablet.month()
        assertEquals(phone.month(), month)
        assertEquals(listOf(lunch), month.entries.filter { it.id == lunch.id })
        assertEquals("USD", month.currency)
        assertEquals("what sync took is not poked", 0, tablet.pokes)
        assertEquals("nothing was deleted, so nothing is checkpointed", 0, tablet.checkpoints)
    }

    @Test
    fun aDeletedEntryWaitsWhileItsUndoIsOpenAndGoesOnlyWiped() = runBlocking<Unit> {
        val phone = syncingPhone()
        val lunch = phone.lunch(NO_CATEGORY)
        val tablet = syncingPhone()
        tablet.take(batchOf(phone))
        assertEquals("Lunch", tablet.database.entries().find(lunch.id)?.note)

        clock.advanceBy(60_000)
        val undo = checkNotNull(phone.repository.deleteEntry(lunch.id))
        assertFalse("not wiped yet", checkNotNull(phone.content.find(lunch.id)).wiped)
        assertTrue("while its Undo is open, the deletion waits on this phone", phone.nothingToSend())
        phone.repository.wipe(undo)
        assertTrue(checkNotNull(phone.content.find(lunch.id)).wiped)
        val deletion = batchOf(phone)
        assertEquals(1, recordsIn(deletion))

        tablet.take(deletion)
        assertEquals(phone.records(), tablet.records())
        val stored = checkNotNull(tablet.database.entries().find(lunch.id))
        assertEquals("no amount, currency, day or note stays on the tablet", BudgetRules.wiped(stored), stored)
        assertEquals(emptyList<Entry>(), tablet.month().entries)
        assertEquals("the write-ahead file still held the note: it is checkpointed", 1, tablet.checkpoints)
        assertEquals(0, tablet.pokes)
    }

    @Test
    fun aDeletedCategoryGoesWithItsLimitsAndItsEntriesStayUnderNoCategory() = runBlocking<Unit> {
        val phone = syncingPhone()
        val food = phone.food()
        val lunch = phone.lunch(food.id)
        phone.repository.setLimit(food.id, DECEMBER, gel(50_000))
        val tablet = syncingPhone()
        tablet.take(batchOf(phone))

        clock.advanceBy(60_000)
        val undo = checkNotNull(phone.repository.deleteCategory(food.id))
        // The batch the tablet took is not confirmed by a server here, so its entry goes again: only it.
        assertEquals("the category and its limit wait while the Undo is open", listOf(lunch.id), phone.sendsNow())
        phone.repository.wipe(undo)
        val deletion = batchOf(phone)
        val limit = phone.database.limits().every().single().record.id
        assertEquals("the category and its limit, wiped", setOf(lunch.id, food.id, limit), idsIn(deletion).toSet())
        tablet.take(deletion)

        assertEquals(phone.records(), tablet.records())
        val month = tablet.month()
        assertEquals(emptyList<Category>(), month.categories)
        assertEquals(emptyList<MonthLimit>(), month.limits)
        assertEquals("the entry is not changed: it shows under No category, and keeps its category", listOf(lunch), month.entries)
        assertTrue(tablet.database.categories().every().single().let { it == BudgetRules.wiped(it) })
        assertTrue(tablet.database.limits().every().single().let { it == BudgetRules.wiped(it) })
    }

    @Test
    fun aLimitSetElsewhereBeforeTheDeletionOfItsCategoryGoesOnBothPhonesInWhicheverOrderTheyCome() = runBlocking<Unit> {
        for (deletionFirst in listOf(true, false)) {
            val phone = syncingPhone()
            val tablet = syncingPhone()
            val food = phone.food()
            val rent = checkNotNull(phone.repository.addCategory("Rent", Kind.SPENDING))
            phone.repository.setLimit(rent.id, DECEMBER, gel(90_000))
            exchange(phone, tablet)

            // The tablet sets a limit, then the phone deletes the category before the two meet again.
            clock.advanceBy(60_000)
            assertEquals(Written.WRITTEN, tablet.repository.setLimit(food.id, DECEMBER, usd(70_000)))
            clock.advanceBy(60_000)
            phone.repository.wipe(checkNotNull(phone.repository.deleteCategory(food.id)))
            val checkpoints = tablet.checkpoints
            val pokes = phone.pokes to tablet.pokes
            if (deletionFirst) exchange(phone, tablet) else exchange(tablet, phone)

            assertEquals("deletion first: $deletionFirst", phone.records(), tablet.records())
            assertEquals("only the limit of the other category is left", rent.id, phone.database.limits().live().single().categoryId)
            val deletion = checkNotNull(phone.database.categories().find(food.id)).record.updatedAt
            for (on in listOf(phone, tablet)) {
                val gone = on.database.limits().every().single { it.record.deletedAt != null }
                assertEquals("it goes with the category's time", deletion to deletion, gone.record.updatedAt to gone.record.deletedAt)
                assertEquals("and holds no content", BudgetRules.wiped(gone), gone)
                assertEquals("its currency is not in use any more", setOf("GEL"), on.repository.currenciesInUse())
            }
            assertTrue("the write-ahead file still held the limit: it is checkpointed", tablet.checkpoints > checkpoints)
            assertEquals("what sync did is not poked", pokes, phone.pokes to tablet.pokes)
            val changes = phone.lastChange() to tablet.lastChange()
            exchange(phone, tablet)
            assertEquals("and nothing goes back and forth", changes, phone.lastChange() to tablet.lastChange())
        }
    }

    @Test
    fun aLimitThatComesForACategoryDeletedAndWipedHereGoesInThePageThatBringsIt() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val food = phone.food()
        exchange(phone, tablet)
        clock.advanceBy(60_000)
        tablet.repository.setLimit(food.id, DECEMBER, usd(70_000))
        val limit = batchOf(tablet)
        clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.deleteCategory(food.id)))
        val checkpoints = phone.checkpoints

        phone.take(limit)

        assertEquals(emptyList<MonthLimitEntity>(), phone.database.limits().live())
        assertEquals("the write-ahead file still held the limit: it is checkpointed", checkpoints + 1, phone.checkpoints)
        assertTrue("the deletion goes to the other phones", phone.database.limits().every().single().record.id in phone.sendsNow())
    }

    @Test
    fun aDeletionOfACategoryThatComesTakesTheOlderLimitsOfThisPhoneWithItInItsPage() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val food = phone.food()
        exchange(phone, tablet)
        clock.advanceBy(60_000)
        tablet.repository.setLimit(food.id, DECEMBER, usd(70_000))
        clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.deleteCategory(food.id)))

        tablet.take(batchOf(phone))

        val deletion = checkNotNull(tablet.database.categories().find(food.id)).record.updatedAt
        val gone = tablet.database.limits().every().single()
        assertEquals("it goes with the category's time", deletion to deletion, gone.record.updatedAt to gone.record.deletedAt)
        assertEquals("and holds no content", BudgetRules.wiped(gone), gone)
    }

    @Test
    fun aLimitSetElsewhereAfterTheDeletionOfItsCategoryStaysAndShowsNowhere() = runBlocking<Unit> {
        for (known in listOf(true, false)) {
            val phone = syncingPhone()
            val tablet = syncingPhone()
            val food = phone.food()
            if (known) phone.repository.setLimit(food.id, DECEMBER, gel(50_000))
            exchange(phone, tablet)
            clock.advanceBy(60_000)
            phone.repository.wipe(checkNotNull(phone.repository.deleteCategory(food.id)))
            clock.advanceBy(60_000)
            tablet.repository.setLimit(food.id, DECEMBER, usd(70_000))
            exchange(phone, tablet)
            phone.repository.sweep()
            tablet.repository.sweep()
            val changes = phone.lastChange() to tablet.lastChange()
            exchange(phone, tablet)

            assertEquals("known before: $known", phone.records(), tablet.records())
            assertEquals("a newer change always wins in sync", usd(70_000).minor, phone.database.limits().live().single().amountMinor)
            assertEquals(emptyList<CategoryRow>(), BudgetSummaries.sections(phone.month(), Locale.UK).spending)
            assertEquals("and nothing goes back and forth", changes, phone.lastChange() to tablet.lastChange())
        }
    }

    /** The known limit of the specification ("A limit of a deleted category", point 6): the order can decide, but the phones never end apart. */
    @Test
    fun whenACategoryComesBackWithANewNameAnOlderLimitGoesOrStaysByTheOrderButTheSameOnEveryPhone() = runBlocking<Unit> {
        for (limitFirst in listOf(true, false)) {
            val phone = syncingPhone()
            val tablet = syncingPhone()
            val old = syncingPhone()
            val food = phone.food()
            exchange(phone, tablet)
            exchange(phone, old)
            clock.advanceBy(60_000)
            old.repository.setLimit(food.id, DECEMBER, usd(70_000))
            clock.advanceBy(60_000)
            phone.repository.wipe(checkNotNull(phone.repository.deleteCategory(food.id)))
            clock.advanceBy(60_000)
            tablet.repository.renameCategory(food.id, "Groceries")
            val limit = batchOf(old)
            val newName = batchOf(tablet)
            for (batch in if (limitFirst) listOf(limit, newName) else listOf(newName, limit)) phone.take(batch)
            // Each phone sends only what it wrote itself, so every two phones meet.
            repeat(2) {
                exchange(phone, tablet)
                exchange(phone, old)
                exchange(tablet, old)
            }

            assertEquals("limit first: $limitFirst", phone.records(), tablet.records())
            assertEquals("limit first: $limitFirst", phone.records(), old.records())
            assertEquals("Groceries", phone.database.categories().live().single().name)
            assertEquals("limit first: $limitFirst", if (limitFirst) 0 else 1, phone.database.limits().live().size)
        }
    }

    @Test
    fun aLimitThatComesWhileTheUndoOfItsCategoryIsOpenComesBackWithTheCategory() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        val food = phone.food()
        exchange(phone, tablet)
        clock.advanceBy(60_000)
        tablet.repository.setLimit(food.id, DECEMBER, usd(70_000))
        clock.advanceBy(60_000)
        val undo = checkNotNull(phone.repository.deleteCategory(food.id))
        phone.take(batchOf(tablet))
        assertTrue(phone.repository.undo(undo))
        phone.repository.wipe(undo)

        val row = BudgetSummaries.sections(phone.month(), Locale.UK).spending.single()
        assertEquals(food, row.category)
        assertTrue("the limit of the tablet counts", row.line is CategoryLine.AgainstLimit)
    }

    @Test
    fun anEntryWhoseCategoryHasNotComeShowsUnderNoCategoryUntilItComesAndALimitShowsNowhere() = runBlocking<Unit> {
        val phone = syncingPhone()
        val food = phone.food()
        val lunch = phone.lunch(food.id)
        phone.repository.setLimit(food.id, DECEMBER, gel(50_000))
        val tablet = phone()

        tablet.takeOne(checkNotNull(phone.database.entries().find(lunch.id)))
        tablet.takeOne(phone.database.limits().every().single())
        val before = tablet.month()
        assertEquals("the entry keeps its category", listOf(lunch), before.entries)
        assertEquals("no category is stored", emptyList<Category>(), before.categories)
        assertEquals("the limit is stored", food.id, before.limits.single().categoryId)
        val shown = BudgetSummaries.sections(before, Locale.UK)
        assertEquals(
            "Month shows the entry under No category, and the limit nowhere",
            listOf(CategoryRow(null, Kind.SPENDING, CategoryLine.Totals(listOf(Total("GEL", BigInteger.valueOf(1_250)))))),
            shown.spending,
        )

        tablet.takeOne(checkNotNull(phone.database.categories().find(food.id)))
        assertEquals(phone.month(), tablet.month())
        assertEquals(phone.records(), tablet.records())
        val after = BudgetSummaries.sections(tablet.month(), Locale.UK).spending.single()
        assertEquals("the entry is back in its category", food, after.category)
        assertTrue("and the limit counts there", after.line is CategoryLine.AgainstLimit)
    }

    @Test
    fun anEditElsewhereAfterADeleteHereWinsAndTheUndoAndTheWipeHereThenLeaveIt() = runBlocking<Unit> {
        val phone = syncingPhone()
        val lunch = phone.lunch(NO_CATEGORY)
        val tablet = syncingPhone()
        tablet.take(batchOf(phone))

        clock.advanceBy(60_000)
        val undo = checkNotNull(tablet.repository.deleteEntry(lunch.id))
        clock.advanceBy(60_000)
        assertEquals(Written.WRITTEN, phone.repository.changeEntry(lunch.id, EntryEdit(note = "Dinner")))
        tablet.take(batchOf(phone))

        assertEquals("the later edit wins as a whole", "Dinner", tablet.repository.findEntry(lunch.id)?.note)
        assertFalse("the Undo acts only on what its delete left", tablet.repository.undo(undo))
        tablet.repository.wipe(undo)
        assertEquals("the wipe too", "Dinner", tablet.repository.findEntry(lunch.id)?.note)
        assertEquals(phone.records(), tablet.records())
        assertEquals("what sync took is not sent back", true, tablet.nothingToSend())
    }

    @Test
    fun aDeletionElsewhereAfterAnEditHereWinsAndLeavesNoContentHere() = runBlocking<Unit> {
        val phone = syncingPhone()
        val lunch = phone.lunch(NO_CATEGORY)
        val tablet = syncingPhone()
        tablet.take(batchOf(phone))

        clock.advanceBy(60_000)
        assertEquals(Written.WRITTEN, tablet.repository.changeEntry(lunch.id, EntryEdit(note = "Dinner")))
        clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.deleteEntry(lunch.id)))
        val pokes = tablet.pokes
        tablet.take(batchOf(phone))

        val stored = checkNotNull(tablet.database.entries().find(lunch.id))
        assertEquals("the later deletion wins as a whole: no note stays", BudgetRules.wiped(stored), stored)
        assertNull(tablet.repository.findEntry(lunch.id))
        assertEquals(phone.records(), tablet.records())
        assertEquals("the write-ahead file still held the note: it is checkpointed", 1, tablet.checkpoints)
        assertEquals("what sync took is not poked", pokes, tablet.pokes)
    }

    @Test
    fun aDeletionElsewhereAfterADeleteHereWhoseUndoIsOpenWinsAndTheUndoHasNothingToBringBack() = runBlocking<Unit> {
        val phone = syncingPhone()
        val lunch = phone.lunch(NO_CATEGORY)
        val tablet = syncingPhone()
        tablet.take(batchOf(phone))

        // The tablet deletes the entry and its Undo is still open when the phone's later deletion comes, already wiped.
        clock.advanceBy(60_000)
        val undo = checkNotNull(tablet.repository.deleteEntry(lunch.id))
        clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.deleteEntry(lunch.id)))
        tablet.take(batchOf(phone))

        val stored = checkNotNull(tablet.database.entries().find(lunch.id))
        assertEquals("the later deletion is wiped: the tablet holds no content of it now", BudgetRules.wiped(stored), stored)
        assertFalse("its Undo has nothing to bring back", tablet.repository.undo(undo))
        assertEquals(phone.records(), tablet.records())
        assertEquals(1, tablet.checkpoints)
    }

    @Test
    fun twoSettingsRecordsMadeApartEndAsOneSettingsCurrencyOnBothPhones() = runBlocking<Unit> {
        val phone = syncingPhone()
        val tablet = syncingPhone()
        phone.repository.setCurrency("USD")
        clock.advanceBy(60_000)
        tablet.repository.setCurrency("EUR")

        val fromPhone = batchOf(phone)
        phone.take(batchOf(tablet))
        tablet.take(fromPhone)

        assertEquals(phone.records(), tablet.records())
        assertEquals(2, phone.database.settings().every().size)
        assertEquals("the newest counts on both", "EUR", phone.month().currency)
        assertEquals("EUR", tablet.month().currency)
    }

    @Test
    fun aCheckpointThatFailsAfterAPageIsTriedAgainAfterTheLastPageAndNeverThrows() = runBlocking<Unit> {
        val phone = syncingPhone()
        val lunch = phone.lunch(NO_CATEGORY)
        val tablet = syncingPhone()
        tablet.take(batchOf(phone))
        clock.advanceBy(60_000)
        phone.repository.wipe(checkNotNull(phone.repository.deleteEntry(lunch.id)))

        tablet.checkpointCannotFinish = true
        val taken = tablet.take(batchOf(phone), more = true)
        assertEquals("the page is written all the same", 1, (taken as ImportResult.Taken).records)
        assertEquals(1, tablet.checkpoints)

        tablet.checkpointCannotFinish = false
        tablet.checkpointFails = true
        tablet.content.afterPage()
        assertEquals("tried again at the next page", 2, tablet.checkpoints)
        tablet.checkpointFails = false
        tablet.checkpointThrows = IllegalStateException("closed")
        tablet.content.afterPage()
        assertEquals("a checkpoint that throws does not reach the repository", 2, tablet.checkpoints)
        tablet.checkpointThrows = null
        tablet.content.afterImport()
        assertEquals(3, tablet.checkpoints)
        tablet.content.afterImport()
        assertEquals("once done, nothing is left to do", 3, tablet.checkpoints)
        assertEquals("a checkpoint after sync pokes nothing", 0, tablet.pokes)
    }

    @Test
    fun theChangesOfTheFourTablesComeLowestChangeNumberFirst() = runBlocking {
        val phone = phone()
        val food = phone.food()
        val lunch = phone.lunch(food.id)
        phone.repository.setLimit(food.id, DECEMBER, gel(50_000))
        phone.repository.setCurrency("USD")
        val limit = phone.database.limits().every().single().record.id
        val settings = phone.database.settings().every().single().record.id

        val all = phone.content.changesSince(0, 100)
        assertEquals(listOf(1L, 2L, 3L, 4L), all.map { it.changeNumber })
        assertEquals(listOf(food.id, lunch.id, limit, settings), all.map { it.id })
        assertEquals(listOf(2L, 3L), phone.content.changesSince(1, 2).map { it.changeNumber })
        assertEquals(listOf(food.id, lunch.id, limit, settings), all.map { checkNotNull(phone.content.find(it.id)).id })
        assertEquals(EntryEntity.TABLE, phone.content.find(lunch.id)?.entry?.type)
        assertEquals(SettingsEntity.TABLE, phone.content.find(settings)?.entry?.type)
        assertNull(phone.content.find("33333333-3333-4333-8333-000000000001"))
        assertTrue("Budget wipes", phone.content.wipes)
        assertFalse(phone.content.fileKeysOnlyOnThisPhone())
        assertFalse(phone.content.hasStream(lunch.id, 0))
        assertFalse(phone.content.wantsStream(lunch.id))
        val fetched = File(temporary.newFolder(), "fetched").apply { writeBytes(ByteArray(3)) }
        assertFalse(phone.content.moveStreamIn(lunch.id, fetched))
        assertFalse("a stream no record names is deleted", fetched.exists())
    }

    @Test
    fun aRecordThatARestoreWouldRefuseIsNotValid() = runBlocking<Unit> {
        val phone = phone()
        val fields = RecordFields("33333333-3333-4333-8333-000000000002", 100, 100, null)
        val deleted = fields.copy(updatedAt = 200, deletedAt = 200)
        val food = CategoryEntity(fields, 0, "Food", Kind.SPENDING.code)
        val lunch = EntryEntity(fields, 0, Kind.SPENDING.code, 1_250, "GEL", NO_CATEGORY, 20_803, "Lunch")
        val limit = MonthLimitEntity(fields, 0, "33333333-3333-4333-8333-000000000003", DECEMBER, 50_000, "GEL")
        val settings = SettingsEntity(fields, 0, "GEL")
        val read = { row: Record<*> -> phone.content.read(1, BudgetBackupCodec.encode(row)) }

        listOf(food, lunch, limit, settings).forEach { assertEquals(fields.id, read(it)?.id) }
        assertTrue("a deleted record in its wiped form", read(BudgetRules.wiped(lunch.copy(record = deleted)))?.wiped == true)
        assertTrue("a deleted one with its content is read, not wiped", read(lunch.copy(record = deleted))?.wiped == false)
        assertNull("another data version", phone.content.read(2, BudgetBackupCodec.encode(lunch)))
        assertNull("a record that is not deleted in the wiped form", read(BudgetRules.wiped(lunch)))
        assertNull("a deleted entry that is partly wiped", read(BudgetRules.wiped(lunch).copy(record = deleted, note = "Lunch")))
        assertNull("a deleted settings record", read(settings.copy(record = deleted)))
        assertNull("a code that is not in Budget's table", read(lunch.copy(currency = "XAU")))
        assertNull("an amount of 0", read(limit.copy(amountMinor = 0)))
        assertNull("a day after 2100", read(lunch.copy(day = 47_847)))
        assertNull("a name with a line break", read(food.copy(name = "Fo\nod")))
        val version1 = fields.copy(id = "0f8fad5b-d9cb-169f-a165-70867728950e")
        assertNull("an ID that is not a version 4 UUID", read(lunch.copy(record = version1)))
        assertNull("a time no record holds", read(lunch.copy(record = fields.copy(updatedAt = -1))))
        assertNull("another type", phone.content.read(1, BackupRecord("note", fields, BudgetBackupCodec.encode(lunch).content)))
        assertNull("another length", phone.content.read(1, BackupRecord(MonthLimitEntity.TABLE, fields, ByteArray(30))))
        assertNotNull(read(limit.copy(amountMinor = null, currency = "")))
    }
}
