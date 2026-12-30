package app.shkriuss.feature.repairs

import android.content.Context
import android.content.SharedPreferences
import app.shkriuss.core.data.RecordTimes

/**
 * The [ReminderState] of each entry with a next one, by the `id` of the
 * entry, in one preferences file of Repairs' private storage
 * (docs/apps/repairs/spec.md, "On this phone only"). It holds IDs, times and
 * numbers, never a title or a name.
 *
 * Up to four lines belong to an entry: `for.`, `mark.`, `snooze.` and
 * `showing.`, each followed by the `id`. A value that cannot be read or is
 * outside its limits counts as missing, and without the reminder number,
 * `for.`, so do the other three.
 *
 * Each write is on the disk when it returns, and writes the whole file. So
 * after one that the disk refused, the next one catches up. One thread at a
 * time may use it: [RepairsReminders] keeps the turns.
 */
internal class ReminderFile(private val preferences: SharedPreferences) {
    /** What counts now, also what the disk refused. */
    private var states: Map<String, ReminderState> = read()

    /** What the disk held when Repairs started. */
    private val atTheStart: Map<String, ReminderState> = states

    /** What the disk holds, or null after it refused a write: it may hold either then. */
    private var onDisk: Map<String, ReminderState>? = states

    /** What is known of the entry [id], whatever its reminder number is now. */
    fun stored(id: String): ReminderState? = states[id]

    /** What was known of the entry [id] when Repairs started, whatever was written since. */
    fun storedAtTheStart(id: String): ReminderState? = atTheStart[id]

    /** What counts of the entry [id] while its reminder number is [number]. */
    fun stateOf(id: String, number: Long): ReminderState = states[id]?.takeIf { it.number == number } ?: ReminderState(number)

    /** Replaces everything. */
    fun writeAll(all: Map<String, ReminderState>) {
        states = all
        store(all)
    }

    /** Writes [changed], with null for an entry that has no reminder any more. If the disk refuses it, it counts all the same while Repairs runs. */
    fun write(changed: Map<String, ReminderState?>) = writeAll(with(changed))

    /** Writes [state] of the entry [id]. False if the disk refuses it: then nothing changes. */
    fun writeOrRefuse(id: String, state: ReminderState): Boolean {
        val next = with(mapOf(id to state))
        return store(next).also { if (it) states = next }
    }

    private fun with(changed: Map<String, ReminderState?>): Map<String, ReminderState> = buildMap {
        putAll(states)
        changed.forEach { (id, state) -> if (state == null) remove(id) else put(id, state) }
    }

    /** Puts [all] on the disk. False if it refuses. */
    private fun store(all: Map<String, ReminderState>): Boolean =
        all == onDisk || preferences.edit().commitOnly(all).also { onDisk = if (it) all else null }

    /**
     * Writes [all] and nothing else, and gives the answer of the disk, which
     * the KTX `edit { }` keeps to itself. Android keeps in memory what the
     * disk refused: clearing first takes that out too.
     */
    private fun SharedPreferences.Editor.commitOnly(all: Map<String, ReminderState>): Boolean {
        clear()
        all.forEach { (id, state) ->
            putLong(NUMBER + id, state.number)
            state.mark?.let { putLong(MARK + id, it) }
            state.snoozeEnd?.let { putLong(SNOOZE + id, it) }
            state.showing?.let { putLong(SHOWING + id, it) }
        }
        return commit()
    }

    private fun read(): Map<String, ReminderState> {
        val lines = preferences.all
        fun value(line: String, allows: (Long) -> Boolean): Long? = (lines[line] as? Long)?.takeIf(allows)
        return lines.keys.filter { it.startsWith(NUMBER) }.map { it.removePrefix(NUMBER) }.mapNotNull { id ->
            val number = value(NUMBER + id) { it in ReminderRule.MINUTES } ?: return@mapNotNull null
            id to ReminderState(
                number,
                mark = value(MARK + id) { it in ReminderRule.MINUTES },
                snoozeEnd = value(SNOOZE + id, RecordTimes::allows),
                showing = value(SHOWING + id, RecordTimes::allows),
            )
        }.toMap()
    }

    /** Where the file is, and its lines. An update that names one of them otherwise forgets every reminder. */
    companion object {
        /** The name of the file. */
        const val NAME: String = "app.shkriuss.repairs"

        private const val NUMBER = "for."
        private const val MARK = "mark."
        private const val SNOOZE = "snooze."
        private const val SHOWING = "showing."

        /** The file of the app that [context] belongs to. */
        fun of(context: Context): ReminderFile = ReminderFile(context.getSharedPreferences(NAME, Context.MODE_PRIVATE))
    }
}
