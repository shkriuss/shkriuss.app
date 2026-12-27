package app.shkriuss.feature.trades

import androidx.room3.useWriterConnection
import androidx.test.platform.app.InstrumentationRegistry
import app.shkriuss.core.sync.SyncTables
import app.shkriuss.core.testing.MigrationTestRule
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.trades.data.TradesDatabase
import app.shkriuss.feature.trades.data.TradesMigrations
import java.io.File
import java.math.BigInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The schema of `trades.db`, from its committed schema file, and the wipe
 * in the bytes of the real files (docs/apps/trades/spec.md, "Data" and
 * "Deleting and the wipe", point 6).
 */
@RunWith(RobolectricTestRunner::class)
class TradesDatabaseTest {
    @get:Rule
    val migrations = MigrationTestRule(InstrumentationRegistry.getInstrumentation(), TradesDatabase::class, TradesDatabase.FILE_NAME)

    private val file: File = context.getDatabasePath(TradesDatabase.FILE_NAME)

    @After
    fun deleteTheFile() {
        context.deleteDatabase(TradesDatabase.FILE_NAME)
    }

    @Test
    fun theNewestSchemaFollowsTheRecordConventions() {
        // The sync_ tables hold the state of sync on this phone, not records (ADR 0044).
        migrations.checkNewestFollowsRecordConventions(exceptTables = SyncTables.NAMES)
    }

    @Test
    fun everyVersionMigratesToTheNewest() {
        migrations.checkEveryVersionMigratesToNewest(TradesMigrations.All)
    }

    @Test
    fun version1HasTheColumnsOfTheSpecification() {
        val columns = migrations.createDatabase(1).use { connection ->
            fun texts(sql: String, column: Int): List<String> = connection.prepare(sql).use { row -> buildList { while (row.step()) add(row.getText(column)) } }
            val tables = texts("SELECT name FROM sqlite_master WHERE type = 'table'", 0).filterNot { it.startsWith("sqlite_") || it.startsWith("room_") || it == "android_metadata" }
            tables.associateWith { texts("PRAGMA table_info(`$it`)", 1).toSet() }
        }
        assertEquals(setOf("trade", "fill", "settings", "change_counter") + SyncTables.NAMES, columns.keys)
        val record = setOf("id", "createdAt", "updatedAt", "deletedAt", "changeNumber")
        assertEquals(record + setOf("asset", "currency", "reason", "lesson", "fillChanges"), columns["trade"])
        assertEquals(record + setOf("tradeId", "side", "day", "minuteOfDay", "quantity", "price", "feeMinor"), columns["fill"])
        assertEquals(record + "currency", columns["settings"])
    }

    @Test
    fun theConnectionThatWritesHasSecureDeleteOn() = withTheFile { database, repository ->
        repository.setCurrency("GEL")
        val secureDelete = database.useWriterConnection { connection ->
            connection.usePrepared("PRAGMA secure_delete") { statement ->
                check(statement.step())
                statement.getLong(0)
            }
        }
        assertEquals(1L, secureDelete)
    }

    @Test
    fun aWipedTradeLeavesNothingInTheFiles() = withTheFile { _, repository ->
        val id = repository.newTradeId()
        repository.addTrade(id, NewTrade("Assetzebra", "USD", "Reasonzebra", BOUGHT.priced()))
        repository.changeTrade(id, TradeEdit(lesson = "Lessonzebra"))
        val all = listOf("Assetzebra", "Reasonzebra", "Lessonzebra")
        all.forEach { assertTrue("The test sees $it while it is there", holds(it)) }
        assertTrue("And the price", holds(PRICE))
        val undo = checkNotNull(repository.deleteTrade(id))
        all.forEach { assertTrue("$it stays until the Undo ends", holds(it)) }
        repository.wipe(undo)
        all.forEach { assertFalse("$it is still in the files", holds(it)) }
        assertFalse("The price is still in the files", holds(PRICE))
    }

    @Test
    fun aWipedBuyLeavesItsNumbersInNoFile() = withTheFile { _, repository ->
        val id = repository.newTradeId()
        repository.addTrade(id, NewTrade("AAPL", "USD", "", BOUGHT))
        val second = repository.newFillId()
        repository.addFill(second, id, BOUGHT.priced())
        val undo = checkNotNull(repository.deleteFill(second))
        assertTrue(holds(PRICE))
        repository.wipe(undo)
        assertFalse(holds(PRICE))
    }

    /** This content at a price whose eight bytes are found in a file. */
    private fun FillContent.priced(): FillContent = copy(dealing = dealing.copy(price = PRICE_UNITS))

    private fun withTheFile(test: suspend (TradesDatabase, TradesRepository) -> Unit) = runBlocking {
        val database = TradesDatabase.open(TradesDatabase.file(context))
        try {
            test(database, TradesRepository(database, TestClock(millis(NOW)), TestIdSource()))
        } finally {
            database.close()
        }
    }

    /** True if [bytes], one character for each, are in the database file or in a file that SQLite keeps beside it. */
    private fun holds(bytes: String): Boolean =
        checkNotNull(file.parentFile?.listFiles()).filter { it.name.startsWith(TradesDatabase.FILE_NAME) }.any { bytes in it.readText(Charsets.ISO_8859_1) }

    private companion object {
        /** 0x0123456789ABCDE hundred-millionths. SQLite keeps a large number as eight bytes, the highest first. */
        const val PRICE_UNITS = 0x0123456789ABCDEL
        val PRICE = String(BigInteger.valueOf(PRICE_UNITS).toByteArray(), Charsets.ISO_8859_1)
    }
}
