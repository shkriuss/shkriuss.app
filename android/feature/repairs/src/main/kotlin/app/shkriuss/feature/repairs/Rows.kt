package app.shkriuss.feature.repairs

import android.icu.text.Collator
import app.shkriuss.core.money.Money
import app.shkriuss.feature.repairs.data.EntryHead
import java.math.BigInteger
import java.time.LocalDate
import java.util.Locale

/** One row of **Things** (docs/apps/repairs/spec.md, "Things", points 3 and 4). */
data class ThingRow(
    /** The thing, or null for the row **Other**. */
    val thing: Thing?,
    /** How many shown entries it has: "12 entries" or "No entries". */
    val entries: Int,
    /** Its earliest next one, or null. */
    val next: DueWork?,
)

/** Work that is due again, as a row names it. */
data class DueWork(
    /** What was done. */
    val title: String,
    /** When it is due. */
    val next: NextOne,
    /** True if its day is before today: "Overdue: Oil change, Sat, 12 Dec". Else "Next: Oil change, Fri, 24 Dec 2027". */
    val isOverdue: Boolean,
)

/** What **Things** shows. */
data class ThingsScreen(
    /** The shown things by name, and last **Other**, if it has an entry. With none: "No things yet." */
    val rows: List<ThingRow>,
    /** Today: a date shows its year only if that is not this year. */
    val today: LocalDate,
)

/** The total of one currency in the card "Total". */
data class Total(
    /** The sum in minor units. It has no limit, so that it is always exact. */
    val minor: BigInteger,
    /** The code of the currency. */
    val currency: String,
)

/** One entry in the list of its thing (docs/apps/repairs/spec.md, "A thing", point 4). */
data class EntryRow(
    /** The `id` of the entry. */
    val id: String,
    /** What was done. */
    val title: String,
    /** The day. */
    val day: LocalDate,
    /** Repair or service. */
    val kind: EntryKind,
    /** The cost, or null. */
    val cost: Money?,
    /** Its first photo, which the row starts with, or null. */
    val photo: Photo?,
    /** How many photos it has. */
    val photos: Int,
    /** Its next one, or null. */
    val next: NextOne?,
)

/** One row of **Next** (docs/apps/repairs/spec.md, "Next", point 3). */
data class NextRow(
    /** The `id` of the entry. */
    val entryId: String,
    /** What was done. */
    val title: String,
    /** The name of its thing, or null in Other. */
    val thing: String?,
    /** When it is due. */
    val next: NextOne,
)

/** What **Next** shows. With no row in either: "Nothing to come." */
data class NextScreen(
    /** Under **Overdue**: the days before today, soonest first. */
    val overdue: List<NextRow>,
    /** Under **To come**: today and later, soonest first. */
    val toCome: List<NextRow>,
    /** Today: "Boiler · Today, 09:00". */
    val today: LocalDate,
)

/** The rows of **Things** when the phone says [phone]. */
internal fun StoredThings.rowsAt(phone: PhoneReading): List<ThingRow> {
    val shown = things.mapTo(HashSet()) { it.id }
    // The soonest is first in the list, so it is the first that each thing gets.
    val soonest = HashMap<String, EntryHead>()
    for (entry in nextOnes) soonest.putIfAbsent(if (entry.thingId in shown) entry.thingId else OTHER, entry)
    fun rowOf(thing: Thing?, entries: Int) = ThingRow(thing, entries, soonest[thing?.id ?: OTHER]?.dueAt(phone))
    val inOther = counts.filterKeys { it !in shown }.values.sum()
    return things.byName(phone.language).map { rowOf(it, counts[it.id] ?: 0) } + if (inOther > 0) listOf(rowOf(null, inOther)) else emptyList()
}

private fun EntryHead.dueAt(phone: PhoneReading): DueWork? = nextOneOf(nextDay, nextMinute)?.let { DueWork(title, it, phone.isOverdue(it)) }

/** What **Next** shows when the phone says [phone]. */
internal fun StoredThings.nextAt(phone: PhoneReading): NextScreen {
    val names = things.associate { it.id to it.name }
    val rows = nextOnes.mapNotNull { entry -> nextOneOf(entry.nextDay, entry.nextMinute)?.let { NextRow(entry.id, entry.title, names[entry.thingId], it) } }
    val (overdue, toCome) = rows.partition { phone.isOverdue(it.next) }
    return NextScreen(overdue, toCome, phone.today)
}

/** The rows of the entries, the latest first. */
internal fun StoredThing.rows(): List<EntryRow> = entries.map { entry ->
    val own = photos[entry.id].orEmpty()
    EntryRow(
        id = entry.id,
        title = entry.title,
        day = dateOf(entry.day),
        kind = EntryKind.of(entry.kind),
        cost = costOf(entry.costMinor, entry.currency),
        photo = own.firstOrNull()?.let { Photo(it.id, it.size) },
        photos = own.size,
        next = nextOneOf(entry.nextDay, entry.nextMinute),
    )
}

/** The total of the costs in each currency, by its code. Nothing is converted. */
internal fun StoredThing.totals(): List<Total> = entries.mapNotNull { costOf(it.costMinor, it.currency) }
    .groupBy { it.currency }
    .toSortedMap()
    .map { (currency, costs) -> Total(costs.fold(BigInteger.ZERO) { sum, cost -> sum + BigInteger.valueOf(cost.minor) }, currency) }

/** These things by name, in the order of [language]. Of two with one name, the older comes first, then the smaller `id`. */
internal fun List<Thing>.byName(language: Locale): List<Thing> {
    val collator = Collator.getInstance(language)
    return sortedWith(Comparator<Thing> { a, b -> collator.compare(a.name, b.name) }.thenBy { it.createdAt }.thenBy { it.id })
}
