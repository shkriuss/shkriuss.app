package app.shkriuss.feature.calendar

import android.content.Context
import android.content.SharedPreferences
import app.shkriuss.core.data.RecordTimes
import java.time.LocalDate

/**
 * What this phone remembers of the reminders of one item
 * (docs/apps/calendar/spec.md, "When it reminds"). It is about this phone
 * alone: it is no record, and never in a backup or in sync.
 */
internal data class Remembered(
    /** The timing key of the item when this was written. The rest counts only while the item has this key ([Item.timingKey]). */
    val writtenFor: String,
    /** The mark: the latest moment that is dealt with, in milliseconds since 1970 UTC. */
    val mark: Long? = null,
    /** The end of its snooze, or null for none. */
    val snoozedUntil: Long? = null,
    /** The time of its notification on screen, or null for none. Only the button of this one works. */
    val showing: Long? = null,
    /** The original day that the snooze and the notification are about. */
    val about: LocalDate? = null,
)

/**
 * The phone-only file of Calendar, `app.shkriuss.calendar`: what
 * [Remembered] says, up to five lines for each item, by its `id`
 * (docs/apps/calendar/spec.md, "On this phone only"). It holds IDs, times,
 * numbers and names of time zones, and never one of the user's words.
 *
 * It keeps nothing itself: Android holds the whole file in memory, and
 * writes all of it with each change. So after a write that the disk
 * refused, this run of Calendar goes on with what it wrote, and the next
 * write brings the file up to date. If Calendar stops before that, what the
 * file lacks counts as missing (spec, "A write fails").
 *
 * One caller at a time ([EventReminders] takes turns). Only [of] may be
 * called at any moment: it sees all that one write left, or none of it.
 */
internal class ReminderMemory(private val file: SharedPreferences) {
    /** True after the disk refused a write: the file on it is older than the one in memory. */
    private var isBehind = false

    /**
     * What is remembered of each item. A line that cannot be read, or that
     * is outside its limits, counts as missing. Lines without the key they
     * were written for count for no item: they are here under no key, so
     * that whoever cleans up finds them.
     */
    fun all(): Map<String, Remembered> {
        val lines = file.all
        return lines.keys.mapNotNullTo(HashSet()) { line -> Line.entries.firstOrNull { line.startsWith(it.start) }?.let { line.removePrefix(it.start) } }
            .associateWith { id -> rememberedOf(id) { lines[it] } }
    }

    /** What is remembered of the item [id], or null for nothing. */
    fun of(id: String): Remembered? =
        if (Line.entries.none { file.contains(it.start + id) }) null else file.all.let { lines -> rememberedOf(id) { lines[it] } }

    /** Writes [changes], by `id`, in one write. Null forgets an item. It counts from now on also if the disk refuses it. */
    fun keep(changes: Map<String, Remembered?>) {
        if (changes.isNotEmpty() || isBehind) write(changes)
    }

    /**
     * Writes [after] for the item [id] only if the disk takes it, and says
     * whether it did. Otherwise everything stays as it was, so that a press
     * of **Snooze 10 min** can come again.
     */
    fun keepIfWritten(id: String, after: Remembered): Boolean {
        val before = of(id)
        if (write(mapOf(id to after))) return true
        // What is in memory is as it was again, whether or not the disk takes this one.
        write(mapOf(id to before))
        return false
    }

    /** Writes at once and not later: the next alarm reads it, perhaps in another run of Calendar. */
    private fun write(changes: Map<String, Remembered?>): Boolean {
        val editor = file.edit()
        for ((id, item) in changes) {
            editor.put(Line.MARK, id, item?.mark)
            editor.put(Line.SNOOZE, id, item?.snoozedUntil)
            editor.put(Line.SHOWING, id, item?.showing)
            editor.put(Line.DAY, id, item?.about?.toEpochDay())
            if (item == null) editor.remove(Line.FOR.start + id) else editor.putString(Line.FOR.start + id, item.writtenFor)
        }
        val written = editor.commit()
        isBehind = !written
        return written
    }

    private fun SharedPreferences.Editor.put(line: Line, id: String, value: Long?) {
        if (value == null) remove(line.start + id) else putLong(line.start + id, value)
    }

    private fun rememberedOf(id: String, read: (line: String) -> Any?): Remembered {
        fun number(line: Line, limits: LongRange): Long? = (read(line.start + id) as? Long)?.takeIf { it in limits }
        return Remembered(
            writtenFor = (read(Line.FOR.start + id) as? String)?.takeIf { it.length <= LONGEST_KEY } ?: NO_KEY,
            mark = number(Line.MARK, TIMES),
            snoozedUntil = number(Line.SNOOZE, TIMES),
            showing = number(Line.SHOWING, TIMES),
            about = number(Line.DAY, DAYS)?.let(LocalDate::ofEpochDay),
        )
    }

    /** The five lines of an item, by how each begins. The item's `id` follows. */
    private enum class Line(val start: String) {
        MARK("mark."),
        SNOOZE("snooze."),
        SHOWING("showing."),
        DAY("day."),
        FOR("for."),
    }

    companion object {
        /** The name of the file, in Calendar's private storage. */
        const val FILE: String = "app.shkriuss.calendar"

        /** The longest timing key that is read back, in characters. */
        const val LONGEST_KEY: Int = 200

        /** The timing key of no item: what is written for it counts for none, but for its mark. */
        const val NO_KEY: String = ""

        /** The times that the file can hold. */
        val TIMES: LongRange = 0..RecordTimes.LAST_MILLIS

        private val DAYS = StoredDays.RANGE.first.toLong()..StoredDays.RANGE.last

        /** The memory in the file of [context]'s app. */
        fun of(context: Context): ReminderMemory = ReminderMemory(context.getSharedPreferences(FILE, Context.MODE_PRIVATE))
    }
}
