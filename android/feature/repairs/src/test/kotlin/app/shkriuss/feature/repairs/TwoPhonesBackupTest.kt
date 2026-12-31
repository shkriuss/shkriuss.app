package app.shkriuss.feature.repairs

import app.shkriuss.core.crypto.StreamLength
import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.testing.TestClock
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.repairs.data.EntryEntity
import app.shkriuss.feature.repairs.data.PhotoEntity
import app.shkriuss.feature.repairs.data.ThingEntity
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Two phones that change the same things, entries and photos in a random
 * order and restore each other's backups in between: a restore loses
 * nothing and takes nothing twice. What must be there after each restore is
 * worked out here from the words of docs/apps/repairs/spec.md, "Backup
 * contents", "Deleting and the wipe" and "When it reminds", not from the
 * code of Repairs.
 */
@RunWith(RobolectricTestRunner::class)
class TwoPhonesBackupTest {
    /** One of the two phones. The first one's `id`s begin at 1. */
    private class Phone(number: Int) {
        val clock = TestClock(NOON)
        val repairs = TestRepairs(ids = IdsFrom(1 + number * 1_000_000L), clock = clock, phone = PhoneContext(context.cacheDir.resolve("phone-$number")))

        /** What each restore told the reminders. */
        val moves = mutableListOf<Map<String, NextOne?>>()
        val backups = repairs.backupContent(NotedMoves { _, moved -> moves += moved })
    }

    @Test
    fun aRestoreGivesTheNewestEditOfEachRecordOfBothPhonesAndItsPhotos() {
        repeat(ROUNDS) { seed ->
            val phones = List(2, ::Phone)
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
                phones.forEach {
                    it.repairs.store.folder.deleteRecursively()
                    it.repairs.close()
                }
            }
        }
    }

    /** What a user does on this phone, by chance, or what happens to one of its photos. */
    private suspend fun Phone.change(random: Random) {
        val rows = repairs.database.everything()
        val thing = rows.filterIsInstance<ThingEntity>().filterNot { it.record.isDeleted }.map { it.record.id }.sorted().randomOrNull(random)
        val entry = rows.filterIsInstance<EntryEntity>().filterNot { it.record.isDeleted }.map { it.record.id }.sorted().randomOrNull(random)
        val next = NextOne(TODAY.plusDays(random.nextLong(1, 4)), 540).takeIf { random.nextBoolean() }
        val repository = repairs.repository
        when (random.nextInt(9)) {
            0 -> repairs.addThing("Thing ${random.nextInt(100)}")
            1, 2 -> repairs.add(content(thing ?: OTHER, "Entry ${random.nextInt(100)}", next = next), List(random.nextInt(3)) { repairs.newPhoto(random.nextLong(1, 50)) })
            3 -> entry?.let { repairs.change(it, EntryChanges(title = To("Again ${random.nextInt(100)}"), next = To(next))) }
            4 -> entry?.let { id ->
                val photos = checkNotNull(repairs.entry(id)).photos.map { it.id }
                repairs.change(id, EntryChanges(photos = PhotoChanges(listOf(repairs.newPhoto(random.nextLong(1, 50))), photos.take(1).toSet())))
            }
            5 -> entry?.let { repository.deleteEntry(it) }
            6 -> thing?.let { repository.deleteThing(it, checkNotNull(repository.currentThing(it)).entries.map { entry -> entry.id }.toSet()) }
            7 -> repairs.streams().sorted().randomOrNull(random)?.let { repairs.store.stream(it).delete() }
            else -> repository.sweep()
        }
    }

    private fun restore(from: Phone, to: Phone, name: String) {
        // As before each backup. A phone that restores can still hold a deleted entry that is not wiped.
        runBlocking { from.repairs.repository.sweep() }
        val backup = from.backups.listed()
        val stored = to.repairs.database.everything()
        val expected = afterARestore(from.repairs.database.everything(), stored)
        val streams = streamsOf(expected, from.repairs.streams() + to.repairs.streams())
        val moved = movedNextOnes(stored, expected)
        to.moves.clear()

        repeat(2) {
            runBlocking { to.backups.restore(backup.checked()) }
            assertEquals("$name, restored ${it + 1} times", expected, to.repairs.database.everything())
            assertEquals("$name, streams", streams, to.repairs.streams())
        }
        assertEquals("$name, once", listOf(moved).filter { it.isNotEmpty() }, to.moves)
        to.repairs.streams().forEach { id ->
            assertEquals("$name, a whole stream", StreamLength.of(to.repairs.photoRow(id).size), to.repairs.store.stream(id).length())
        }
    }

    /** Of each record the newest edit, and with the same time the stored one. Then what is deleted is wiped, and each older photo of a deleted entry goes with it. */
    private fun afterARestore(backup: Set<Record<*>>, stored: Set<Record<*>>): Set<Record<*>> {
        val newest = (stored.toList() + backup).groupBy { it::class to it.record.id }.map { (_, both) -> both.maxBy { it.record.updatedAt } }
        val deleted = newest.filterIsInstance<EntryEntity>().filter { it.record.isDeleted }.associate { it.record.id to it.record.updatedAt }
        return newest.map { row ->
            when (row) {
                is ThingEntity -> if (row.record.isDeleted) RepairsRules.wiped(row) else row
                is EntryEntity -> if (row.record.isDeleted) RepairsRules.wiped(row) else row
                is PhotoEntity -> {
                    val gone = deleted[row.entryId]?.takeIf { !row.record.isDeleted && it > row.record.updatedAt }
                    when {
                        gone != null -> RepairsRules.wiped(row).copy(record = row.record.goneAt(gone))
                        row.record.isDeleted -> RepairsRules.wiped(row)
                        else -> row
                    }
                }
                else -> row
            }
        }.toSet()
    }

    private fun RecordFields.goneAt(time: Long) = copy(updatedAt = time, deletedAt = time)

    /** Each photo that is not deleted has its stream, if one of the phones had it. */
    private fun streamsOf(rows: Set<Record<*>>, there: Set<String>): Set<String> =
        rows.filterIsInstance<PhotoEntity>().filterNot { it.record.isDeleted }.map { it.record.id }.toSet() intersect there

    /** The entries that remind of another next one than before, or of none now. */
    private fun movedNextOnes(before: Set<Record<*>>, after: Set<Record<*>>): Map<String, NextOne?> {
        fun of(rows: Set<Record<*>>) = rows.filterIsInstance<EntryEntity>().associate { it.record.id to if (it.record.isDeleted) null else nextOneOf(it.nextDay, it.nextMinute) }
        val old = of(before)
        return of(after).filter { (id, next) -> old[id] != next }
    }

    /** Other IDs than those of the other phone, and the same in every run. */
    private class IdsFrom(private var next: Long) : IdSource {
        override fun newId(): String = TestIdSource.idNumber(next++)
    }

    private companion object {
        const val ROUNDS = 25
        const val STEPS = 60
    }
}
