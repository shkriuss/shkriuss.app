package app.shkriuss.feature.trades

import android.content.Context
import android.os.Bundle
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteDriver
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.data.BEFORE_FIRST_CHANGE
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordDao
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordWriter
import app.shkriuss.core.data.SecureDelete
import app.shkriuss.core.data.SyncTake
import app.shkriuss.core.data.SystemSqliteDriver
import app.shkriuss.core.money.DecimalMarks
import app.shkriuss.core.testing.StartedModels
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.core.testing.inMemoryTestDatabaseBuilder
import app.shkriuss.feature.trades.data.FillEntity
import app.shkriuss.feature.trades.data.SettingsEntity
import app.shkriuss.feature.trades.data.TradeEntity
import app.shkriuss.feature.trades.data.TradesDatabase
import java.math.BigDecimal
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.robolectric.Shadows.shadowOf

internal val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

internal val TBILISI: ZoneId = ZoneId.of("Asia/Tbilisi")

/** The time of the tests: Sunday 27 December 2026, 10:00:30 in Tbilisi. Half a minute shows that forms keep whole minutes. */
internal val NOW: LocalDateTime = LocalDateTime.of(2026, 12, 27, 10, 0, 30)

internal val POINT = DecimalMarks(decimal = '.', grouping = ',')
internal val COMMA = DecimalMarks(decimal = ',', grouping = '.')

internal fun millis(time: LocalDateTime): Long = time.atZone(TBILISI).toInstant().toEpochMilli()

/** The number [text] in hundred-millionths, worked out without the code under test. */
internal fun units(text: String): Long = BigDecimal(text).multiply(BigDecimal("100000000")).longValueExact()

internal fun at(text: String): LocalDateTime = LocalDateTime.parse(text)

/** A buy of [quantity] at [price], with a fee in minor units. */
internal fun buy(quantity: String, price: String, time: String = "2026-11-12T14:05", feeMinor: Long = 0): FillContent =
    FillContent(Dealing(Side.BUY, units(quantity), units(price)), at(time), feeMinor)

/** A sell of [quantity] at [price], as [buy]. */
internal fun sell(quantity: String, price: String, time: String = "2026-12-16T10:30", feeMinor: Long = 0): FillContent =
    buy(quantity, price, time, feeMinor).let { it.copy(dealing = it.dealing.copy(side = Side.SELL)) }

/** The buy and the sell of the specification's example, which give +120.50 USD. */
internal val BOUGHT = buy("10", "100", feeMinor = 100)
internal val SOLD = sell("10", "112.25", feeMinor = 100)

/** This content as a stored one, for the rules that need no database. */
internal fun FillContent.asFill(id: String = "a", createdAt: Long = 0): Fill = Fill(id, createdAt, dealing, time, feeMinor)

/**
 * A database of Trades in memory, on [driver]. It is open when this returns: if the
 * first user of a new database is cancelled while Room opens it, the next
 * connection finds no tables.
 */
internal fun memoryDatabase(driver: SQLiteDriver = SystemSqliteDriver()): TradesDatabase =
    inMemoryTestDatabaseBuilder<TradesDatabase>(context).setDriver(driver).addCallback(SecureDelete).build()
        .also { runBlocking { it.settings().tryTables() } }

/** Every record of the table, deleted ones too. */
internal fun <T : Record<T>> RecordDao<T>.all(): List<T> = runBlocking { changedSince(BEFORE_FIRST_CHANGE, Int.MAX_VALUE) }

internal fun TradesDatabase.trade(id: String): TradeEntity = runBlocking { checkNotNull(trades().find(id)) }

internal fun TradesDatabase.fill(id: String): FillEntity = runBlocking { checkNotNull(fills().find(id)) }

/** Stores [row] with its own times, as a page of sync does with a record that wins. */
internal fun TradesDatabase.take(row: TradeEntity) = take(trades(), row)

internal fun TradesDatabase.take(row: FillEntity) = take(fills(), row)

internal fun TradesDatabase.take(row: SettingsEntity) = take(settings(), row)

private fun <T : Record<T>> TradesDatabase.take(dao: RecordDao<T>, row: T) = runBlocking {
    val taken = RecordWriter(this@take, dao, TestClock(), TestIdSource()).takeFromSync(row) { _, _ -> error("The same time twice") }
    check(taken.answer == SyncTake.TAKEN) { "The stored record is newer" }
}

/** How long a wait of a test lasts before it fails. Only a fault takes so long, or a very busy machine. */
private const val LONGEST_MILLIS = 30_000L

/** This record as another phone would send it: changed [later] milliseconds after its last change, and deleted if [deleted]. */
internal fun RecordFields.changed(later: Long = 1, deleted: Boolean = false): RecordFields =
    copy(updatedAt = updatedAt + later, deletedAt = if (deleted) updatedAt + later else null)

/** Every write to [table] fails, as when the storage is full. */
internal fun TradesDatabase.refuseWrites(table: String) = sql(
    "CREATE TRIGGER no_insert_$table BEFORE INSERT ON $table BEGIN SELECT RAISE(ABORT, 'full'); END",
    "CREATE TRIGGER no_update_$table BEFORE UPDATE ON $table BEGIN SELECT RAISE(ABORT, 'full'); END",
)

/** Ends [refuseWrites]. */
internal fun TradesDatabase.acceptWrites(table: String) = sql("DROP TRIGGER no_insert_$table", "DROP TRIGGER no_update_$table")

internal fun TradesDatabase.sql(vararg statements: String) = runBlocking {
    useWriterConnection { connection -> statements.forEach { connection.executeSQL(it) } }
}

/**
 * Stops what runs in this scope and waits until it ended: a wipe that began runs to its end, also in a scope that is over,
 * and must not find the database closed.
 */
internal fun CoroutineScope.end() {
    // Read here: in the blocks below, `coroutineContext` is their own.
    val job = coroutineContext.job
    runBlocking { checkNotNull(withTimeoutOrNull(LONGEST_MILLIS) { job.cancelAndJoin() }) { "It did not end" } }
}

/** Waits for a value that [isRight] accepts, while the main thread does its work. */
internal fun <T> StateFlow<T>.await(isRight: (T) -> Boolean): T {
    var seen = value
    eventually({ "The last value was $seen" }) { isRight(value.also { seen = it }) }
    return seen
}

/** Waits until [condition] is true, while the main thread does its work. */
internal fun eventually(message: () -> String = { "It did not happen" }, condition: () -> Boolean) {
    val end = System.nanoTime() + LONGEST_MILLIS * 1_000_000
    while (true) {
        shadowOf(Looper.getMainLooper()).idle()
        if (condition()) return
        check(System.nanoTime() < end, message)
        Thread.sleep(2)
    }
}

/** Fails if [condition] becomes false within 300 milliseconds: for what must not happen on another thread. */
internal fun stays(condition: () -> Boolean) {
    val end = System.nanoTime() + 300_000_000
    while (System.nanoTime() < end) {
        shadowOf(Looper.getMainLooper()).idle()
        check(condition()) { "It changed" }
        Thread.sleep(2)
    }
}

/**
 * Runs all work at once where it began, as `Dispatchers.Unconfined` does.
 * After [hold], what begins waits for [release]: so a test can act between
 * a press and the work that follows it.
 */
internal class HeldWork : CoroutineDispatcher() {
    private val waiting = ArrayDeque<Runnable>()
    private var isHeld = false

    override fun isDispatchNeeded(context: CoroutineContext): Boolean = synchronized(waiting) { isHeld }

    override fun dispatch(context: CoroutineContext, block: Runnable) {
        synchronized(waiting) { if (isHeld) waiting.addLast(block) else null } ?: block.run()
    }

    fun hold() = synchronized(waiting) { isHeld = true }

    fun release() = synchronized(waiting) {
        isHeld = false
        waiting.toList().also { waiting.clear() }
    }.forEach(Runnable::run)
}

/**
 * What the ViewModels of a test work on: a database in memory, the
 * repository on it, the snackbars, and a clock at [NOW] that the screens
 * read again only when the test says so. A second phone needs other `ids`:
 * two [TestIdSource] give the same ones. End it with [close].
 */
internal class TradesParts(val ids: IdSource = TestIdSource()) {
    val clock = TestClock(millis(NOW))
    val database: TradesDatabase = memoryDatabase()

    /** The currency of the phone's region. */
    var region = "USD"

    /** How many actions said that they wrote. */
    var changes = 0
    val repository = TradesRepository(database, clock, ids, checkpoint = { true }, defaultCurrency = { region }, changed = { changes++ })
    val work = HeldWork()
    val scope = CoroutineScope(SupervisorJob() + work)
    val snackbars: TradesSnackbars = TradesSnackbars(repository, scope, work)
    val now: TradesNow = TradesNow(clock, scope, { TBILISI }) { awaitCancellation() }
    val year = ShownYear(now)
    var marks = POINT
    private val models = StartedModels()

    fun list() = started(TradesViewModel(repository, work))

    fun trade(saved: SavedStateHandle = SavedStateHandle()) = started(TradeViewModel(repository, snackbars, saved, scope, work))

    fun results() = started(ResultsViewModel(repository, year, work))

    fun settings() = started(SettingsViewModel(repository, snackbars, scope, work))

    fun newTradeForm(saved: SavedStateHandle = SavedStateHandle()) =
        started(NewTradeFormViewModel(repository, snackbars, now, saved, scope, work) { marks })

    fun tradeForm(saved: SavedStateHandle = SavedStateHandle()) = started(TradeFormViewModel(repository, snackbars, saved, scope, work))

    fun fillForm(saved: SavedStateHandle = SavedStateHandle(), work: CoroutineContext = this.work) =
        started(FillFormViewModel(repository, snackbars, now, saved, scope, work) { marks })

    private fun <T : ViewModel> started(model: T): T = models.started(model)

    /** Stores a trade with [fills], and returns its `id`. */
    fun add(asset: String, vararg fills: FillContent, currency: String = "USD", reason: String = ""): String = runBlocking {
        val id = repository.newTradeId()
        repository.addTrade(id, NewTrade(asset, currency, reason, fills.first()))
        fills.drop(1).forEach { addFill(id, it) }
        id
    }

    /** Adds [fill] to the trade [tradeId], and returns its `id`. */
    fun addFill(tradeId: String, fill: FillContent): String = runBlocking {
        repository.newFillId().also { check(repository.addFill(it, tradeId, fill) == Written.WRITTEN) }
    }

    fun find(tradeId: String): Trade? = runBlocking { repository.findTrade(tradeId) }

    /** The `id`s of the buys and sells of the trade [tradeId], the earliest first. */
    fun fillIds(tradeId: String): List<String> = find(tradeId)?.fills.orEmpty().map { it.id }

    fun close() {
        models.end()
        scope.end()
        database.close()
    }
}

/**
 * True if nothing of a form is kept under [name]. The name itself stays,
 * with null: AndroidX passes over an empty handle, and keeps the copy of
 * the last turn of the phone in its place.
 */
internal fun SavedStateHandle.keepsNoForm(name: String): Boolean = keys() == setOf(name) && get<Bundle>(name) == null
