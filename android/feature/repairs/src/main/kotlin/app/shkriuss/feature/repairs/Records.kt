package app.shkriuss.feature.repairs

import app.shkriuss.core.money.Money
import app.shkriuss.core.photos.files.NewFile
import java.time.LocalDate

/** What stands for the `id` of a thing where an entry has none: the entry is in the fixed group **Other**, which is no record. */
const val OTHER: String = ""

/** A shown thing. */
data class Thing(
    /** The `id` of its record. */
    val id: String,
    /** When it was made, in milliseconds since 1970 UTC. Between two things with one name, the older comes first. */
    val createdAt: Long,
    /** Its name. */
    val name: String,
)

/** What kind of work an entry is. Repairs only shows it: nothing depends on it. */
enum class EntryKind(
    /** The value of the column `kind`. */
    val stored: Int,
) {
    /** **Repair**, which a new entry starts as. */
    REPAIR(0),

    /** **Service**. */
    SERVICE(1),
    ;

    internal companion object {
        /** The kind that is stored as [stored]. */
        fun of(stored: Int): EntryKind = entries.first { it.stored == stored }
    }
}

/** The day and the time on which the work of an entry is due again, as the phone's clock will show them. */
data class NextOne(
    /** The day. */
    val day: LocalDate,
    /** The time, in minutes after midnight. */
    val minute: Int,
) {
    /**
     * Both as one number, the **local minute**: how many minutes the phone's
     * clock shows since 1970-01-01 00:00. It is the reminder number of an
     * entry too (docs/apps/repairs/spec.md, "When it reminds", point 2):
     * another day or time is another number.
     */
    internal val localMinute: Long
        get() = day.toEpochDay() * MINUTES_PER_DAY + minute

    private companion object {
        const val MINUTES_PER_DAY = 1_440L
    }
}

/** A photo of an entry, without its key. */
data class Photo(
    /** The `id` of its record, which also names its stream. */
    val id: String,
    /** The length of the JPEG in bytes, before encryption. */
    val size: Long,
)

/** What an entry holds besides its photos. */
data class EntryContent(
    /** The `id` of its thing as it is stored, also of one that is deleted or not here, or [OTHER]. */
    val thingId: String,
    /** Repair or service. */
    val kind: EntryKind,
    /** What was done. */
    val title: String,
    /** The day. */
    val day: LocalDate,
    /** The cost, or null for none. */
    val cost: Money?,
    /** The note, or empty. */
    val note: String,
    /** The next one, or null for none. */
    val next: NextOne?,
)

/** A shown entry. */
data class Entry(
    /** The `id` of its record. */
    val id: String,
    /** What it holds. */
    val content: EntryContent,
    /** Its photos, in photo order. */
    val photos: List<Photo>,
)

/** What a Save does to the photos of an entry. */
class PhotoChanges(
    /** The photos that were made in the form, in that order. */
    val new: List<NewFile> = emptyList(),
    /** The `id`s of the stored photos that were removed in the form. */
    val removed: Set<String> = emptySet(),
) {
    /** True if it does nothing. */
    val isEmpty: Boolean
        get() = new.isEmpty() && removed.isEmpty()
}

/** A value that a Save writes in the place of the stored one. It can be null itself: a cost or a next one that goes. */
class To<out T>(val value: T)

/**
 * What a Save writes of a stored entry (docs/apps/repairs/spec.md, "The
 * entry form", rule 6). What is null stays as it is stored then: the form
 * may show an older value than the one that sync brought meanwhile. A cost
 * counts as one with its currency, and the day of a next one with its time.
 */
class EntryChanges(
    /** The new thing. */
    val thingId: To<String>? = null,
    /** The new kind. */
    val kind: To<EntryKind>? = null,
    /** The new words. */
    val title: To<String>? = null,
    /** The new day. */
    val day: To<LocalDate>? = null,
    /** The new cost. */
    val cost: To<Money?>? = null,
    /** The new note. */
    val note: To<String>? = null,
    /** The new next one. */
    val next: To<NextOne?>? = null,
    /** What becomes of the photos. */
    val photos: PhotoChanges = PhotoChanges(),
) {
    /** True if there is nothing to write. */
    val isEmpty: Boolean
        get() = listOf(thingId, kind, title, day, cost, note, next).all { it == null } && photos.isEmpty

    internal companion object {
        /** What makes [now] of an entry whose form opened with [first], with what the form did to its photos. */
        fun of(first: EntryContent, now: EntryContent, photos: PhotoChanges): EntryChanges {
            fun <T> changed(value: (EntryContent) -> T): To<T>? = value(now).takeIf { it != value(first) }?.let(::To)
            return EntryChanges(
                thingId = changed { it.thingId },
                kind = changed { it.kind },
                title = changed { it.title },
                day = changed { it.day },
                cost = if (now.cost != first.cost) To(now.cost) else null,
                note = changed { it.note },
                next = if (now.next != first.next) To(now.next) else null,
                photos = photos,
            )
        }
    }
}

/** Where a new entry comes from that **Log it** opened: its Save takes the next one from the old entry (docs/apps/repairs/spec.md, "Log it"). */
data class LoggedEntry(
    /** The `id` of the old entry. */
    val id: String,
    /** The next one that **Log it** was pressed for. If the old entry has another by then, that one stays. */
    val next: NextOne,
)

/** What a Save, or another write of a stored record, did. */
enum class Written {
    /** It is written. */
    WRITTEN,

    /** Nothing changed, so nothing is written. */
    NOTHING,

    /** The record is deleted or not stored, so nothing is written. */
    GONE,
}
