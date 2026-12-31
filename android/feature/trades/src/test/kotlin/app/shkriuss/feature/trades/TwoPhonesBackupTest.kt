package app.shkriuss.feature.trades

import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.trades.data.FillEntity
import app.shkriuss.feature.trades.data.TradeEntity
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Two phones that change the same trades in a random order and restore each
 * other's backups in between: a restore loses nothing and takes nothing
 * twice. What must be there after each restore is worked out here from the
 * words of docs/apps/trades/spec.md, "Backup contents" and "Deleting and
 * the wipe", not from the code of Trades.
 */
@RunWith(RobolectricTestRunner::class)
class TwoPhonesBackupTest {
    @Test
    fun aRestoreGivesTheNewestEditOfEachRecordOfBothPhones() {
        repeat(ROUNDS) { seed ->
            val phones = listOf(TradesParts(), TradesParts(IdsFrom(1_000_000)))
            try {
                val random = Random(seed)
                repeat(STEPS) {
                    val phone = phones.random(random)
                    phone.clock.advanceBy(random.nextLong(0, 4))
                    if (random.nextInt(8) == 0) {
                        restore(from = phones.first { it != phone }, to = phone, "seed $seed, step $it")
                    } else {
                        runBlocking { phone.change(random) }
                    }
                }
            } finally {
                phones.forEach(TradesParts::close)
            }
        }
    }

    /** What a user does on this phone, by chance. */
    private suspend fun TradesParts.change(random: Random) {
        val shown = repository.journal().first().getOrThrow().trades.map { it.id }.sorted()
        val trade = shown.randomOrNull(random)
        val fill = trade?.let(::fillIds)?.sorted()?.randomOrNull(random)
        val content = buy("${random.nextInt(1, 9)}", "${random.nextInt(0, 9)}")
        when (random.nextInt(8)) {
            0 -> add("New ${random.nextInt(100)}", content)
            1 -> trade?.let { addFill(it, content) }
            2 -> fill?.let { repository.changeFill(it, FillEdit(dealing = content.dealing)) }
            3 -> fill?.let { repository.deleteFill(it) }
            4 -> trade?.let { repository.deleteTrade(it) }
            5 -> trade?.let { repository.changeTrade(it, TradeEdit(lesson = "Lesson ${random.nextInt(100)}")) }
            6 -> repository.setCurrency(listOf("USD", "EUR", "GEL").random(random))
            else -> repository.sweep()
        }
    }

    private fun restore(from: TradesParts, to: TradesParts, name: String) = runBlocking {
        // As before each backup. A phone that restores can still hold a deleted trade that is not wiped.
        from.repository.sweep()
        val backup = from.backupContent().listed()
        val expected = afterARestore(from.database.everything(), to.database.everything())

        repeat(2) {
            to.backupContent().restore(ListedBackup(backup))
            assertEquals("$name, restored ${it + 1} times", expected, to.database.everything())
        }
    }

    /** Of each record the newest edit, and with the same time the stored one. Then what is deleted is wiped, and each older buy or sell of a deleted trade goes with it. */
    private fun afterARestore(backup: Set<Record<*>>, stored: Set<Record<*>>): Set<Record<*>> {
        val newest = (stored.toList() + backup).groupBy { it::class to it.record.id }.map { (_, both) -> both.maxBy { it.record.updatedAt } }
        val deletedTrades = newest.filterIsInstance<TradeEntity>().filter { it.record.isDeleted }.associate { it.record.id to it.record.updatedAt }
        return newest.map { row ->
            when (row) {
                is TradeEntity -> if (row.record.isDeleted) TradesRules.wiped(row) else row
                is FillEntity -> {
                    val gone = deletedTrades[row.tradeId]?.takeIf { !row.record.isDeleted && it > row.record.updatedAt }
                    when {
                        gone != null -> TradesRules.wiped(row).copy(record = row.record.goneAt(gone))
                        row.record.isDeleted -> TradesRules.wiped(row)
                        else -> row
                    }
                }
                else -> row
            }
        }.toSet()
    }

    private fun RecordFields.goneAt(time: Long) = copy(updatedAt = time, deletedAt = time)

    /** Other IDs than those of a [TestIdSource], and the same in every run. */
    private class IdsFrom(private var next: Long) : IdSource {
        override fun newId(): String = TestIdSource.idNumber(next++)
    }

    private companion object {
        const val ROUNDS = 25
        const val STEPS = 60
    }
}
