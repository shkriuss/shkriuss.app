package app.shkriuss.feature.calendar

import androidx.room3.withReadTransaction
import app.shkriuss.feature.calendar.data.CalendarDatabase
import java.time.LocalDate

/**
 * Reads which items have reminders, for [EventReminders]. Each read is one
 * read transaction, so an event and the records of its single dates are
 * always seen as they fit together.
 */
internal class ReminderReads(private val database: CalendarDatabase) {
    private val events = database.events()
    private val occurrences = database.occurrences()

    /**
     * By `id`, every item with a reminder that can still show something on
     * [today] or later, also one whose calendar is hidden, and those of
     * [ids] that are still items with a reminder. An `id` of [ids] that is
     * not in it is no such item any more.
     */
    suspend fun all(today: LocalDate, ids: Set<String>): Map<String, RemindingItem> {
        // The date of an item in its own time zone and the phone's can differ. A clock set outside the stored days finds none, or all.
        val from = today.minusDays(Occurrences.DAYS_BETWEEN_ZONES + 1).coerceIn(LocalDate.EPOCH, StoredDays.LAST).let(StoredDays::of)
        return database.withReadTransaction {
            val changedDates = occurrences.changedRemindingFrom(from).associateByTo(HashMap()) { it.record.id }
            val whole = events.liveRemindingFrom(from).associateByTo(HashMap()) { it.record.id }
            for (some in ids.filter { it !in whole && it !in changedDates }.chunked(MOST_AT_ONCE)) {
                events.liveRemindingOf(some).associateByTo(whole) { it.record.id }
                occurrences.changedRemindingOf(some).associateByTo(changedDates) { it.record.id }
            }
            val daysOfTheirOwn = occurrences.daysOfTheirOwn(StoredDays.RANGE.first, StoredDays.RANGE.last)
                .groupBy({ it.eventId }, { StoredDays.dateOf(it.originalDay) })
            changedDates.mapValues { (_, row) -> RemindingItem(row.toItem(eventCalendarId = null)) } +
                whole.mapValues { (id, row) -> RemindingItem(row.toItem(), daysOfTheirOwn[id].orEmpty().toSet()) }
        }
    }

    /** The item [id] as it is stored now, or null if it is none any more or has no reminder. */
    suspend fun find(id: String): RemindingItem? = database.withReadTransaction {
        val event = events.liveRemindingOf(listOf(id)).firstOrNull()
        if (event != null) {
            RemindingItem(event.toItem(), occurrences.liveOf(id).mapTo(HashSet()) { StoredDays.dateOf(it.originalDay) })
        } else {
            occurrences.changedRemindingOf(listOf(id)).firstOrNull()?.let { RemindingItem(it.toItem(eventCalendarId = null)) }
        }
    }

    /**
     * Those of [came] that are still items, stored as the version that came
     * or as a newer one with the same timing and the same reminders. A page
     * that the database took back left an older version.
     */
    suspend fun storedAsTheyCame(came: List<ItemFromSync>): List<ItemFromSync> = database.withReadTransaction {
        came.filter { item ->
            val updatedAt = (events.find(item.id) ?: occurrences.find(item.id))?.record?.updatedAt
            updatedAt != null && updatedAt >= item.updatedAt && timingKeyOf(item.id) == item.timingKey
        }
    }

    /** The timing key ([Item.timingKey]) of [id] while it is an item with a reminder, or null. Call it in a transaction. */
    suspend fun timingKeyOf(id: String): String? =
        (events.liveRemindingOf(listOf(id)).firstOrNull()?.toItem() ?: occurrences.changedRemindingOf(listOf(id)).firstOrNull()?.toItem(eventCalendarId = null))
            ?.timingKey

    private companion object {
        /** How many `id`s one query names. SQLite takes 32,766. */
        const val MOST_AT_ONCE = 500
    }
}
