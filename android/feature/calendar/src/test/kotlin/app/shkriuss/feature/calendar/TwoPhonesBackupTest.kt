package app.shkriuss.feature.calendar

import app.shkriuss.core.data.IdSource
import app.shkriuss.core.data.Record
import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.isDeleted
import app.shkriuss.core.testing.TestIdSource
import app.shkriuss.feature.calendar.data.CalendarEntity
import app.shkriuss.feature.calendar.data.EventEntity
import app.shkriuss.feature.calendar.data.OccurrenceEntity
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Two phones that change the same events and dates in a random order and
 * restore each other's backups in between: a restore loses nothing and
 * takes nothing twice. What must be there after each restore is worked out
 * here from the words of docs/apps/calendar/spec.md, "Backup contents" and
 * "Deleting and the wipe", not from the code of Calendar.
 */
@RunWith(RobolectricTestRunner::class)
class TwoPhonesBackupTest {
    /** How many changed dates lost to another phone's, over all rounds. */
    private var lost = 0

    @Test
    fun aRestoreGivesTheNewestEditOfEachRecordOfBothPhones() {
        repeat(ROUNDS) { seed ->
            val phones = listOf(CalendarParts(), CalendarParts(IdsFrom(1_000_000)))
            try {
                val random = Random(seed)
                repeat(STEPS) {
                    val phone = phones.random(random)
                    phone.clock.advanceBy(random.nextLong(0, 4))
                    if (random.nextInt(6) == 0) {
                        restore(from = phones.first { it != phone }, to = phone, "seed $seed, step $it")
                    } else {
                        runBlocking { phone.change(random) }
                    }
                }
            } finally {
                phones.forEach(CalendarParts::close)
            }
        }
        assertTrue("The same date was changed on both phones, and one of them lost: $lost times", lost > 0)
    }

    /** What a user does on this phone, by chance. */
    private suspend fun CalendarParts.change(random: Random) {
        val events = database.events().every().filter { !it.record.isDeleted }.map { it.record.id }.sorted()
        val calendar = database.calendars().live().map { it.record.id }.sorted().randomOrNull(random)
        val event = events.randomOrNull(random)
        // Few of them, so that both phones often change the same one.
        val date = listOf("2026-11-16", "2026-11-19").random(random).let(::day)
        val words = "New ${random.nextInt(100)}"
        when (random.nextInt(12)) {
            0, 1 -> repository.addEvent(newEvent(words, STANDUP, calendar ?: MY_CALENDAR, reminders = listOf(15)))
            2 -> repository.addCalendar(words, CalendarColour.entries.random(random))
            3 -> calendar?.let { repository.flipShown(it) }
            4 -> calendar?.takeIf { random.nextInt(3) == 0 }?.let { repository.deleteCalendar(it, repository.eventIdsOf(it)) }
            5 -> event?.takeIf { random.nextInt(2) == 0 }?.let { repository.deleteEvent(it) }
            6 -> event?.let { repository.changeEvent(it, EventEdit(wasAllDay = false, note = words)) }
            7, 8, 9 -> event?.let { repository.changeDate(it, date, EventEdit(wasAllDay = false, title = words)) }
            10 -> event?.let { repository.deleteDate(it, date) }
            else -> repository.flipShown(ShownGroup.entries.random(random))
        }
    }

    private fun restore(from: CalendarParts, to: CalendarParts, name: String) = runBlocking {
        // As before each backup. A phone that restores can still hold a deleted event that is not wiped.
        from.repository.sweep()
        val backup = from.backupContent().listed()
        val expected = afterARestore(from.database.everything(), to.database.everything())

        repeat(2) {
            to.backupContent().restore(ListedBackup(backup))
            assertEquals("$name, restored ${it + 1} times", expected, to.database.everything())
        }
    }

    /**
     * Of each record the newest edit, and with the same time the stored one.
     * Then what is deleted is wiped, and so is each changed date that is
     * older than another record of the same date: it goes at the time of the
     * newest one.
     */
    private fun afterARestore(backup: Set<Record<*>>, stored: Set<Record<*>>): Set<Record<*>> {
        val newest = (stored.toList() + backup).groupBy { it::class to it.record.id }.map { (_, both) -> both.maxBy { it.record.updatedAt } }
        val timesOfDates = newest.filterIsInstance<OccurrenceEntity>().filter { !it.record.isDeleted }
            .groupBy({ it.eventId to it.originalDay }, { it.record.updatedAt }).mapValues { it.value.max() }
        return newest.map { row ->
            when (row) {
                is CalendarEntity -> if (row.record.isDeleted) CalendarRules.wiped(row) else row
                is EventEntity -> if (row.record.isDeleted) CalendarRules.wiped(row) else row
                is OccurrenceEntity -> {
                    val newer = timesOfDates[row.eventId to row.originalDay]?.takeIf { !row.record.isDeleted && row.cancelled == 0 && it > row.record.updatedAt }
                    when {
                        newer != null -> CalendarRules.wiped(row).copy(record = row.record.goneAt(newer)).also { lost++ }
                        row.record.isDeleted -> CalendarRules.wiped(row)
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
        const val ROUNDS = 20
        const val STEPS = 60
    }
}
