package app.shkriuss.feature.trades

import android.database.SQLException
import app.shkriuss.core.crypto.ShkCrypto
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.sync.CourierCall
import app.shkriuss.core.sync.ExportRequest
import app.shkriuss.core.sync.ExportResult
import app.shkriuss.core.sync.ImportResult
import app.shkriuss.core.sync.SyncClient
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.sync.SyncKeys
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.random.Random
import org.junit.rules.TemporaryFolder

/** The largest batch a phone of a test sends. */
private val A_BATCH = ExportRequest(comparison = false, mostRecords = 1_000, mostBytes = 524_288)

/**
 * The phones of a test, with one recovery key and one clock, and sync on.
 * The Sync app and the server are left out: a batch of one phone becomes
 * the page of another, byte for byte as the server would hand it over.
 */
internal class SyncPhones(private val folder: TemporaryFolder) {
    val clock = TestClock(millis(NOW))
    val server = SyncId(Random(1).nextBytes(16))
    val epoch = SyncId(Random(2).nextBytes(16))
    private val phones = mutableListOf<SyncPhone>()
    private val recoveryKey by lazy { crypto().setup.createRecoveryKey() }

    private fun crypto(): ShkCrypto = SoftwareKeysApp(folder.newFolder(), TradesServices.APP_NAME).crypto

    /** One more phone. Its first comparison of everything is over, so what it writes from now on is ordinary. */
    suspend fun phone(): SyncPhone {
        val crypto = crypto().also { it.setup.storeDerivedKeys(recoveryKey) }
        return SyncPhone(this, phones.size + 1L, crypto, folder.newFolder()).also {
            phones += it
            it.client.setOn(true)
            it.client.status(it.call)
        }
    }

    /**
     * What each phone has to send goes to each other one, in the order of
     * [among], until no phone writes anything more. No server confirms a
     * batch here, so it goes again each time; a record that a phone has
     * already writes nothing there.
     */
    suspend fun exchange(vararg among: SyncPhone) {
        repeat(10) {
            val before = among.map { it.lastChange() }
            for (from in among) {
                val batch = from.batchNow() ?: continue
                among.filter { it !== from }.forEach { it.take(batch) }
            }
            if (among.map { it.lastChange() } == before) return
        }
        error("The phones write for ever")
    }

    fun close() = phones.forEach { it.database.close() }
}

/** One phone with Trades: its database, its repository and its sync. The number keeps its `id`s apart from those of every other phone. */
internal class SyncPhone(all: SyncPhones, number: Long, crypto: ShkCrypto, fetches: File) {
    private val clock = all.clock
    val database = memoryDatabase()

    private var nextId = number * 1_000_000
    val ids = IdSource { TestIdSource.idNumber(nextId++) }

    /** The writes of Trades' own that would poke the Sync app. */
    var pokes = 0

    /** How often the write-ahead file was to be cut. */
    var cuts = 0

    /** What a cut gives: false while a read is open, and an exception as SQLite or a closed database would throw. */
    var cut: () -> Boolean = { true }

    val repository = TradesRepository(
        database,
        clock,
        ids,
        checkpoint = {
            cuts++
            cut()
        },
        defaultCurrency = { "USD" },
        changed = { pokes++ },
    )
    val content = TradesSyncContent(database, repository, clock, ids)
    val client = SyncClient(database, content, SyncKeys.ofSealer(crypto.records), clock, fetches)
    val call = CourierCall(1, all.server, all.epoch, SyncId(Random(number).nextBytes(16)), crypto.records.keyIds().current)
    private val epoch = all.epoch

    /** How far this phone has fetched: the number of the last record of the last page. */
    private var cursor = 0L

    /** What this phone would send now, or null if that is nothing. */
    suspend fun batchNow(): ByteArray? = when (val sent = client.export(call, A_BATCH)) {
        is ExportResult.Batch -> sent.bytes
        ExportResult.NothingToSend -> null
    }

    /** The `id` of each record that this phone would send now. */
    suspend fun sendsNow(): Set<String> = batchNow()?.let(::recordsIn).orEmpty().map { it.first }.toSet()

    /** Takes [batch] of another phone as the next page of the server, with [more] pages after it or not. */
    suspend fun take(batch: ByteArray?, more: Boolean = false): ImportResult.Taken {
        val records = recordsIn(checkNotNull(batch) { "The other phone sent nothing" })
        val through = cursor + records.size
        val page = ByteArrayOutputStream()
        page.write(ByteBuffer.allocate(38).put(0).put(epoch.toBytes()).putLong(cursor).putLong(through).put(if (more) 1 else 0).putInt(records.size).array())
        records.forEachIndexed { index, (id, sealed) ->
            val uuid = UUID.fromString(id)
            page.write(ByteBuffer.allocate(24).putLong(uuid.mostSignificantBits).putLong(uuid.leastSignificantBits).putLong(cursor + index + 1).array())
            page.write(sealed)
        }
        val taken = client.import(call, page.toByteArray())
        check(taken is ImportResult.Taken) { "The page was not taken: $taken" }
        cursor = through
        return taken
    }

    /** The number of the last change on this phone: it moves with each record written, also one from sync. */
    suspend fun lastChange(): Long = content.changesSince(0, Int.MAX_VALUE).lastOrNull()?.changeNumber ?: 0

    /** Every stored record, deleted ones too, in an order that is the same on every phone. */
    fun records(): List<Record<*>> = database.everything().sortedBy { it.record.id }

    /** Stores a trade with [fills], and returns its `id`. */
    suspend fun add(asset: String, vararg fills: FillContent): String = repository.newTradeId().also { id ->
        repository.addTrade(id, NewTrade(asset, "USD", "", fills.first()))
        fills.drop(1).forEach { addFill(id, it) }
    }

    /** Adds [fill] to the trade [tradeId], and returns its `id`. */
    suspend fun addFill(tradeId: String, fill: FillContent): String =
        repository.newFillId().also { check(repository.addFill(it, tradeId, fill) == Written.WRITTEN) }

    /** Deletes the trade [id], whose **Undo** then ends at once. */
    suspend fun deleteForGood(id: String) = repository.wipe(checkNotNull(repository.deleteTrade(id)))

    /** The records of a batch: the `id` of each, and its sealed bytes with their length before them. */
    private fun recordsIn(batch: ByteArray): List<Pair<String, ByteArray>> {
        val bytes = ByteBuffer.wrap(batch).also { it.position(50) }
        return List(bytes.getInt()) {
            val id = UUID(bytes.getLong(), bytes.getLong()).toString()
            val length = bytes.getInt(bytes.position())
            id to ByteArray(4 + length).also(bytes::get)
        }
    }

    companion object {
        /** SQLite's words for a database that another connection holds. */
        val BUSY: () -> Boolean = { throw SQLException("busy") }
    }
}
