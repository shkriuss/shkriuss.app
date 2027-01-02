package app.shkriuss.feature.calendar

import app.shkriuss.core.data.Record
import app.shkriuss.core.data.isDeleted
import app.shkriuss.feature.calendar.data.CalendarEntity
import app.shkriuss.feature.calendar.data.EventEntity
import app.shkriuss.feature.calendar.data.OccurrenceEntity
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Three phones that change the same calendars, events and dates, delete
 * and undo, sync and restore each other's backups in a random order
 * (docs/apps/calendar/spec.md, "Sync", "What syncs"). In the end each
 * record is on every phone as its latest write left it: nothing is lost,
 * comes back or is there twice.
 */
@RunWith(RobolectricTestRunner::class)
class ThreePhonesSyncTest {
    @get:Rule
    val temporary = TemporaryFolder()

    /** How many changed dates lost to another phone's, over all rounds. */
    private var lost = 0

    @Test
    fun threePhonesEndWithTheLatestWriteOfEachRecord() {
        repeat(ROUNDS) { seed ->
            val server = TestServer(temporary)
            val clock = clockAt()
            val phones = List(3) { SyncingPhone(server, it + 1, clock) }
            try {
                runBlocking { live("seed $seed", phones, Random(seed)) }
            } finally {
                phones.forEach(SyncingPhone::close)
            }
        }
        assertTrue("Two phones changed the same date, and one of them lost: $lost times", lost > 0)
    }

    private suspend fun live(name: String, phones: List<SyncingPhone>, random: Random) {
        val written = mutableMapOf<String, Record<*>>()
        suspend fun note() = phones.forEach { it.noteIn(written) }
        repeat(STEPS) {
            val phone = phones.random(random)
            // Two writes never have the same time here: that case has tests of its own.
            phone.clock.advanceBy(random.nextLong(1, 4))
            when (random.nextInt(12)) {
                0, 1, 2 -> phone.sync.sync(most = random.nextInt(1, 5))
                3 -> phone.sync.fetch()
                4 -> phone.sync.send()
                5 -> if (random.nextInt(2) == 0) phone.restoreBackupOf(phones.random(random))
                else -> phone.change(random)
            }
            note()
        }
        phones.forEach { it.endUndo() }
        note()
        var rounds = 0
        while (phones.sumOf { it.sync.sync().also { note() } } > 0) check(++rounds < 10) { "$name: the records go back and forth" }

        val everywhere = written.values.toSet()
        for (phone in phones) {
            assertEquals(name, everywhere, phone.database.everything())
            assertEquals("$name: a date that lost stays", emptyList<Record<*>>(), phone.database.occurrences().lost())
            assertEquals(name, phones.first().shown(), phone.shown())
        }
        // One that lost is deleted with the time of the one that counts.
        val (deleted, counting) = everywhere.filterIsInstance<OccurrenceEntity>().partition { it.record.isDeleted }
        lost += deleted.count { gone -> counting.any { it.record.updatedAt == gone.record.updatedAt } }
    }

    /** Keeps in [written] the latest state of each record that this phone holds. Once a record is deleted, its wiped form stands for it. */
    private suspend fun SyncingPhone.noteIn(written: MutableMap<String, Record<*>>) = database.everything().forEach { row ->
        val now = when {
            !row.record.isDeleted -> row
            row is CalendarEntity -> CalendarRules.wiped(row)
            row is EventEntity -> CalendarRules.wiped(row)
            row is OccurrenceEntity -> CalendarRules.wiped(row)
            else -> row
        }
        val before = written[row.record.id]
        if (before == null || now.record.updatedAt > before.record.updatedAt) written[row.record.id] = now
    }

    /** What a user does on this phone, by chance. */
    private suspend fun SyncingPhone.change(random: Random) {
        val event = database.events().every().filter { !it.record.isDeleted }.map { it.record.id }.sorted().randomOrNull(random)
        val calendar = database.calendars().live().map { it.record.id }.sorted().randomOrNull(random)
        // Few of them, so that two phones often change the same one.
        val date = listOf("2026-11-16", "2026-11-19").random(random)
        val words = "New ${random.nextInt(100)}"
        when (random.nextInt(14)) {
            0 -> add(newEvent(words, STANDUP, calendar ?: MY_CALENDAR, reminders = listOf(15)))
            1 -> repository.addCalendar(words, CalendarColour.entries.random(random))
            2 -> calendar?.let { repository.flipShown(it) }
            3 -> repository.flipShown(ShownGroup.entries.random(random))
            4 -> event?.let { rename(it, words) }
            5, 6, 7 -> event?.let { repository.changeDate(it, day(date), EventEdit(wasAllDay = false, title = words)) }
            8 -> event?.let { id -> withUndo(id) { (repository.deleteDate(id, day(date)) as? DateDelete.Deleted)?.undo } }
            9 -> event?.let { id -> withUndo(id) { repository.deleteEvent(id) } }
            10 -> calendar?.takeIf { random.nextInt(3) == 0 }?.let { id -> withUndo(id) { repository.deleteCalendar(id, repository.eventIdsOf(id)) } }
            11, 12 -> undo()
            else -> endUndo()
        }
    }

    private suspend fun SyncingPhone.withUndo(id: String, delete: suspend () -> Undo?) {
        endUndo()
        snackbars.offer(snackbars.leaveCount(), deleting = id) { delete()?.let(CalendarMessage::Deleted) }
    }

    /** A backup ends the Undo of its phone. After a restore comes the sweep, which leaves an Undo that is open here. */
    private suspend fun SyncingPhone.restoreBackupOf(other: SyncingPhone) {
        other.endUndo()
        other.repository.sweep()
        val backup = other.backupContent().listed()
        backupContent().restore(ListedBackup(backup))
    }

    private fun SyncingPhone.backupContent() = CalendarBackupContent(database, clock, { error("A backup makes no record") }) { write ->
        snackbars.inTurn { openUndo ->
            write()
            repository.sweep(openUndo)
        }
    }

    private companion object {
        const val ROUNDS = 10
        const val STEPS = 80
    }
}
