package app.shkriuss.feature.calendar

import java.text.Collator
import java.util.Locale

/** The calendars by name, in the phone's language order: that of [locale]. Of two names that sort the same, the older comes first, then the smaller `id` (docs/apps/calendar/spec.md, "Settings"). */
internal fun List<OwnCalendar>.inOrder(locale: Locale): List<OwnCalendar> {
    val collator = Collator.getInstance(locale)
    // The keys once for each name: a collator compares slowly.
    return map { it to collator.getCollationKey(it.name) }
        .sortedWith(compareBy({ it.second }, { it.first.createdAt }, { it.first.id }))
        .map { it.first }
}
