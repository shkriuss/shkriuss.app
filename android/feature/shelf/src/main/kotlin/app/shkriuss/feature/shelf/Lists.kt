package app.shkriuss.feature.shelf

import app.shkriuss.feature.shelf.data.ItemHead
import java.text.Collator
import java.util.Locale

/**
 * What the field **Search items** looks for (docs/apps/shelf/spec.md,
 * "Search"): the text that was typed, on one line and without the spaces
 * at both ends. Case is ignored: both sides are lower-cased by Unicode's
 * rules. Nothing else is folded, so "e" does not match "é".
 */
class Search(typed: String) {
    /** What was typed, for "No items match “drill”." */
    val words: String = ShelfText.oneLine(typed).trim()

    private val wanted = words.lowercase(Locale.ROOT)

    /** True if nothing is searched, so that the list is whole. */
    val isEmpty: Boolean
        get() = words.isEmpty()

    /** True if [text] holds the words. */
    fun isIn(text: String): Boolean = wanted in text.lowercase(Locale.ROOT)

    override fun equals(other: Any?): Boolean = other is Search && words == other.words

    override fun hashCode(): Int = words.hashCode()
}

/** One item in a list. */
data class ItemRow(
    /** The `id` of the item. */
    val id: String,
    /** What it is. */
    val name: String,
    /** The name of its place, or null for "No place". The rows of an open place leave it out. */
    val place: String?,
    /** Where in the place it is, or empty. */
    val spot: String,
    /** How many there are. The row says so from 2. */
    val pieces: Int,
    /** Its first photo, in photo order, or null. */
    val photo: Photo?,
    /** True if only the note holds what is searched: the line ends with "In the note". */
    val isFoundInNote: Boolean = false,
)

/** The rows of the lists of items, each by name (docs/apps/shelf/spec.md, "Items", "Search" and "A place"). */
internal object ItemRows {
    /** The rows of **Items** that [search] finds, in the order of [language]. */
    fun of(shelf: Shelf, search: Search, language: Locale): List<ItemRow> {
        val names = shelf.places.associate { it.id to it.name }
        return shelf.items.mapNotNull { item ->
            val place = names[item.placeId]
            val isFound = search.isEmpty || search.isIn(item.name) || search.isIn(item.spot) || (place != null && search.isIn(place))
            when {
                isFound -> item to rowOf(item, place, shelf)
                item.id in shelf.foundInNote -> item to rowOf(item, place, shelf).copy(isFoundInNote = true)
                else -> null
            }
        }.byName(language) { (item, _) -> NamedRecord(item.name, item.createdAt, item.id) }.map { (_, row) -> row }
    }

    /** The rows of the open place [placeId]. [NO_PLACE] has also the items whose place is deleted or not here. */
    fun inPlace(shelf: Shelf, placeId: String, language: Locale): List<ItemRow> {
        val names = shelf.places.associate { it.id to it.name }
        return shelf.items
            .filter { item -> (item.placeId.takeIf { it in names } ?: NO_PLACE) == placeId }
            .byName(language) { NamedRecord(it.name, it.createdAt, it.id) }
            .map { rowOf(it, names[it.placeId], shelf) }
    }

    private fun rowOf(item: ItemHead, place: String?, shelf: Shelf) =
        ItemRow(item.id, item.name, place, item.spot, item.pieces, shelf.firstPhotos[item.id])
}

/** One place in the list **Places**. */
data class PlaceRow(
    /** The `id` of the place. */
    val id: String,
    /** Its name. */
    val name: String,
    /** How many shown items are in it: "12 items", "1 item" or "No items". */
    val items: Int,
)

/** The rows of **Places** (docs/apps/shelf/spec.md, "Places", points 1 and 2). */
data class PlacesRows(
    /** The shown places, by name. */
    val places: List<PlaceRow> = emptyList(),
    /** How many shown items are under **No place**, which has a row after the places if it is not 0. */
    val inNoPlace: Int = 0,
) {
    /** True for "No places yet". */
    val isEmpty: Boolean
        get() = places.isEmpty() && inNoPlace == 0

    internal companion object {
        /** The rows for [read], in the order of [language]. */
        fun of(read: PlacesAndCounts, language: Locale): PlacesRows {
            val shown = read.places.mapTo(HashSet()) { it.id }
            return PlacesRows(
                read.places.inOrder(language).map { PlaceRow(it.id, it.name, read.counts[it.id] ?: 0) },
                inNoPlace = read.counts.filterKeys { it !in shown }.values.sum(),
            )
        }
    }
}

/** These places by name, in the order of [language]. */
internal fun List<Place>.inOrder(language: Locale): List<Place> = byName(language) { NamedRecord(it.name, it.createdAt, it.id) }

/** What a list by name sorts by. */
private class NamedRecord(val name: String, val createdAt: Long, val id: String)

/** This list by name, as [language] orders letters. Two of the same name may be there: the older comes first, then the smaller `id`. */
private fun <T> List<T>.byName(language: Locale, recordOf: (T) -> NamedRecord): List<T> {
    val collator = Collator.getInstance(language)
    // One key for each name: a collator compares two texts much slower than two keys.
    return map { one -> recordOf(one).let { Triple(collator.getCollationKey(it.name), it, one) } }
        .sortedWith(compareBy({ it.first }, { it.second.createdAt }, { it.second.id }))
        .map { it.third }
}
