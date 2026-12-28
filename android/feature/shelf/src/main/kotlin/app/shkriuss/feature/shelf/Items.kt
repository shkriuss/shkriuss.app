package app.shkriuss.feature.shelf

import app.shkriuss.core.photos.files.NewFile
import app.shkriuss.feature.shelf.data.ItemHead
import app.shkriuss.feature.shelf.data.PhotoHead

/** What stands for the `id` of a place where there is none: an item in it is under **No place**. */
const val NO_PLACE: String = ""

/** A place that is not deleted. */
data class Place(
    /** The record's `id`. */
    val id: String,
    /** When it was made, in milliseconds since 1970 UTC. It decides only between two with the same name. */
    val createdAt: Long,
    /** Its name. */
    val name: String,
)

/** A photo that is not deleted. Its key stays in the repository. */
data class Photo(
    /** The record's `id`, which names its stream. */
    val id: String,
    /** The JPEG's length in bytes, before encryption. */
    val size: Long,
) {
    internal companion object {
        /** **Photo order**: by when they were added, their position in their Save, and `id` (docs/apps/shelf/spec.md, "Table `photo`"). */
        val ORDER: Comparator<PhotoHead> = compareBy({ it.createdAt }, { it.position }, { it.id })

        fun of(head: PhotoHead) = Photo(head.id, head.size)
    }
}

/** What an item holds besides its photos: what Save writes of a new one, and what the form of a stored one opens with. */
data class ItemContent(
    /** What it is. */
    val name: String,
    /** The `id` of its place as it is stored, also one that is deleted or not here, or [NO_PLACE]. */
    val placeId: String,
    /** Where in the place it is. */
    val spot: String,
    /** How many there are. */
    val pieces: Int,
    /** The note. */
    val note: String,
)

/** An item that is not deleted. */
data class Item(
    /** The record's `id`. */
    val id: String,
    /** What it holds. */
    val content: ItemContent,
    /** Its photos, in photo order. */
    val photos: List<Photo>,
)

/** Everything that the lists of items show, read in one go. */
data class Shelf(
    /** The shown places, in no order. */
    val places: List<Place>,
    /** The shown items, in no order. */
    val items: List<ItemHead>,
    /** The first photo of each item that has one, by the `id` of the item. */
    val firstPhotos: Map<String, Photo>,
    /** The `id`s of the items whose note matches the search. Empty with no search. */
    val foundInNote: Set<String> = emptySet(),
)

/** The shown places and how many items are in each. */
data class PlacesAndCounts(
    /** The shown places, in no order. */
    val places: List<Place>,
    /** How many shown items name a place, by the `id` that they name: also that of a place which is not shown, and [NO_PLACE]. */
    val counts: Map<String, Int>,
)

/** The place and the spot of an item, which save as one: a spot says nothing in another place (docs/apps/shelf/spec.md, "The item form", rule 4). */
data class Whereabouts(
    /** The `id` of the place, or [NO_PLACE]. */
    val placeId: String,
    /** Where in the place. */
    val spot: String,
)

/** What a Save does to the photos of an item. */
class PhotoEdit(
    /** The photos made in the form, in the order they were made. */
    val new: List<NewFile> = emptyList(),
    /** The `id`s of the stored photos removed in the form. */
    val removed: Set<String> = emptySet(),
) {
    /** True if it changes nothing. */
    val isEmpty: Boolean
        get() = new.isEmpty() && removed.isEmpty()
}

/**
 * What a Save of a stored item changes. Null leaves a value as it is
 * stored then, so that it never brings back one that sync changed
 * meanwhile (docs/apps/shelf/spec.md, "The item form", rule 4).
 */
class ItemEdit(
    /** The new name. */
    val name: String? = null,
    /** The new place and spot, if one of them changed. */
    val whereabouts: Whereabouts? = null,
    /** The new number of pieces. */
    val pieces: Int? = null,
    /** The new note. */
    val note: String? = null,
    /** The new and the removed photos. */
    val photos: PhotoEdit = PhotoEdit(),
) {
    /** True if it changes nothing, so that Save writes nothing. */
    val isEmpty: Boolean
        get() = name == null && whereabouts == null && pieces == null && note == null && photos.isEmpty

    /** The edit that a form makes. */
    companion object {
        /** What changed from [first], which the form opened with, to [now], with [photos]. */
        fun between(first: ItemContent, now: ItemContent, photos: PhotoEdit): ItemEdit = ItemEdit(
            name = now.name.takeIf { it != first.name },
            whereabouts = Whereabouts(now.placeId, now.spot).takeIf { it != Whereabouts(first.placeId, first.spot) },
            pieces = now.pieces.takeIf { it != first.pieces },
            note = now.note.takeIf { it != first.note },
            photos = photos,
        )
    }
}

/** What a write of the repository did. */
enum class Written {
    /** It is written. */
    WRITTEN,

    /** It would have changed nothing, so nothing is written. */
    NO_CHANGE,

    /** The item or the place is deleted or not stored. Nothing is written. */
    IS_GONE,
}
