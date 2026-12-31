package app.shkriuss.feature.shelf

import android.os.Bundle
import app.shkriuss.core.photos.FormPhotos
import app.shkriuss.core.photos.PhotoStep
import app.shkriuss.core.photos.PhotosInForm

/** The fields of the item form, as they are typed. */
data class ItemFields(
    /** **Name**. */
    val name: String,
    /** **Place**: the `id` that the item names, or [NO_PLACE]. It stays also if that place is deleted, until the user chooses another. */
    val placeId: String,
    /** **Exact spot**. */
    val spot: String,
    /** **How many**. */
    val pieces: String,
    /** **Note**. */
    val note: String,
) {
    /** What these fields hold once they are right, or null while one is wrong. */
    internal fun toContent(): ItemContent? {
        val number = Pieces.of(pieces)
        if (number == null || ItemProblems.of(this).any) return null
        return ItemContent(ShelfText.ITEM_NAME.toStore(name), placeId, ShelfText.SPOT.toStore(spot), number, ShelfText.NOTE.toStore(note))
    }

    internal companion object {
        /** The fields of a form that opens with [content]. */
        fun of(content: ItemContent) = ItemFields(content.name, content.placeId, content.spot, content.pieces.toString(), content.note)
    }
}

/** The words under the fields of the item form (docs/apps/shelf/spec.md, "The item form", rules 1 and 2). Null or false: the field is right. */
data class ItemProblems(
    /** Under **Name**. */
    val name: TextProblem? = null,
    /** Under **Exact spot**. */
    val spot: TextProblem? = null,
    /** Under **How many**: "Enter a number from 1 to 9,999." */
    val pieces: Boolean = false,
    /** Under **Note**. */
    val note: TextProblem? = null,
) {
    /** True if a field is wrong, so that Save does nothing. */
    val any: Boolean
        get() = this != NONE

    /** The words that show already, as the fields are [now]: they change or go while the user types. New ones wait for the next Save. */
    internal fun following(now: ItemProblems): ItemProblems = ItemProblems(
        name = now.name.takeIf { name != null },
        spot = now.spot.takeIf { spot != null },
        pieces = now.pieces && pieces,
        note = now.note.takeIf { note != null },
    )

    internal companion object {
        /** No words. */
        val NONE: ItemProblems = ItemProblems()

        /** What is wrong in [fields]. */
        fun of(fields: ItemFields): ItemProblems = ItemProblems(
            name = ShelfText.ITEM_NAME.problemOf(fields.name),
            spot = ShelfText.SPOT.problemOf(fields.spot),
            pieces = Pieces.of(fields.pieces) == null,
            note = ShelfText.NOTE.problemOf(fields.note),
        )
    }
}

/** Why a Save wrote nothing though every field is right: the words above the buttons. */
enum class SaveProblem {
    /** "Could not save the item. Try again." */
    NOT_SAVED,

    /** "Shelf keeps 10,000 items. Delete some to add more." */
    TOO_MANY_ITEMS,
}

/** The item form while it is open: "New item" or "Edit item" (docs/apps/shelf/spec.md, "The item form"). Its photos are in [FormPhotos]. */
data class ItemForm(
    /** The item that it edits, or null for a new one. */
    val itemId: String?,
    /** What it opened with. Save writes what differs from this. */
    val first: ItemContent,
    /** The fields now. */
    val fields: ItemFields = ItemFields.of(first),
    /** The words under the fields, once a Save was refused. */
    val problems: ItemProblems = ItemProblems.NONE,
    /** Counts the Saves that a wrong field refused. At each one the screen goes to the first wrong field. */
    val refusals: Int = 0,
    /** Why the last Save wrote nothing, until the next. */
    val saveProblem: SaveProblem? = null,
    /** True while the question "Discard your changes?" shows. */
    val asksDiscard: Boolean = false,
    /** True while Save writes. The form then takes no other press and no change. */
    val isSaving: Boolean = false,
    /** True if the sheet was swiped away while Save writes. It shows again only if the Save is refused. */
    val isAway: Boolean = false,
    /** Which form this is, counted from 1. The screen starts each one afresh. It keeps its number after a stop. */
    val opening: Int = 0,
    /** The `id` of a record that a running Save makes: the new item, or the first new photo. Null if it makes none. */
    internal val makes: String? = null,
    /** True once the screen of this form is gone for good while Save writes. A refused Save then ends the form. */
    internal val isAbandoned: Boolean = false,
) {
    /** True while a press counts. */
    internal val takesPresses: Boolean
        get() = !isSaving && !asksDiscard

    /** True if closing loses something that was typed, or a new item that a refused Save did not store. */
    internal val isChanged: Boolean
        get() = isTyped || (itemId == null && saveProblem != null)

    /** Spaces that Save would cut count for nothing. */
    private val isTyped: Boolean
        get() = ShelfText.ITEM_NAME.toStore(fields.name) != first.name ||
            fields.placeId != first.placeId ||
            ShelfText.SPOT.toStore(fields.spot) != first.spot ||
            Pieces.of(fields.pieces) != first.pieces ||
            ShelfText.NOTE.toStore(fields.note) != first.note

    internal companion object {
        /** **Add an item** in the place [placeId]. */
        fun new(placeId: String) = ItemForm(itemId = null, first = ItemContent(name = "", placeId, spot = "", pieces = 1, note = ""))
    }
}

/** What the item form shows. */
data class ItemFormScreen(
    /** The form, or null while none is open. */
    val form: ItemForm? = null,
    /** The shown places by name, for the dialog "Place". */
    val places: List<Place> = emptyList(),
    /** The photos of the form that opened or closed last. */
    internal val itsPhotos: FormPhotos = FormPhotos(),
    /** True while the item cannot be read. */
    internal val isItemUnread: Boolean = false,
    /** True while the places cannot be read. */
    internal val arePlacesUnread: Boolean = false,
) {
    /**
     * Its photos. The form and its photos open and close one after the
     * other: in that moment there is none, and none can be added. Nor can
     * one while the stored ones are not known, as after a stop: nobody knows
     * yet how many the item still takes.
     */
    val photos: FormPhotos
        get() = itsPhotos.of(form?.opening, ShelfLimits.MOST_PHOTOS).let { if (it.areKnown) it else it.copy(canAdd = false) }

    /** The chosen place, or null for "No place": also if it is deleted or not here. */
    val place: Place?
        get() = form?.let { open -> places.firstOrNull { it.id == open.fields.placeId } }

    /** True for "Could not open your items." in the open form, which keeps what was typed. */
    val couldNotRead: Boolean
        get() = isItemUnread || arePlacesUnread || photos.areUnread
}

/** What Android keeps of an open item form while Shelf waits in the background, so that it comes back after a stop. */
internal class KeptForm(
    /** The form, as it opens again. */
    val form: ItemForm,
    /** The `id` that its running Save makes, or null if none ran. */
    val makes: String?,
    /** Its photos, as they open again: without the new ones, which only the memory held. */
    val photos: PhotosInForm,
) {
    /** Writes and reads what Android keeps. */
    companion object {
        /** [open] and [photos] for Android. */
        fun toBundle(open: ItemForm, photos: PhotosInForm): Bundle = Bundle().also {
            it.putString(ITEM, open.itemId)
            it.putBundle(FIRST, open.first.toBundle())
            it.putBundle(FIELDS, open.fields.toBundle())
            it.putStringArrayList(REMOVED, ArrayList(photos.removed))
            // The answer of the picker still comes after a stop. That of the camera comes too, but its file goes.
            it.putBoolean(IS_PICKING, photos.step == PhotoStep.PICKER)
            it.putBoolean(ARE_LOST, photos.areLost || photos.new.isNotEmpty() || photos.step.isMaking || photos.step == PhotoStep.CAMERA)
            it.putString(MAKES, open.makes)
        }

        /** What [toBundle] kept, or null if it is not whole. It opens again as the form [opening], the number that it had. */
        fun of(kept: Bundle, opening: Int): KeptForm? {
            val itemId = kept.getString(ITEM)
            return KeptForm(
                form = ItemForm(
                    itemId,
                    first = kept.getBundle(FIRST)?.toContent() ?: return null,
                    fields = kept.getBundle(FIELDS)?.toFields() ?: return null,
                    opening = opening,
                ),
                makes = kept.getString(MAKES),
                photos = PhotosInForm(
                    opening,
                    ownerId = itemId,
                    stored = if (itemId == null) emptyList() else null,
                    removed = kept.getStringArrayList(REMOVED).orEmpty().toSet(),
                    areLost = kept.getBoolean(ARE_LOST),
                    step = if (kept.getBoolean(IS_PICKING)) PhotoStep.PICKER else PhotoStep.NONE,
                ),
            )
        }

        private const val ITEM = "item"
        private const val FIRST = "first"
        private const val FIELDS = "fields"
        private const val REMOVED = "removed"
        private const val IS_PICKING = "isPicking"
        private const val ARE_LOST = "areLost"
        private const val MAKES = "makes"

        private const val NAME = "name"
        private const val PLACE = "place"
        private const val SPOT = "spot"
        private const val PIECES = "pieces"
        private const val NOTE = "note"

        private fun ItemFields.toBundle(): Bundle = Bundle().also {
            it.putString(NAME, name.start())
            it.putString(PLACE, placeId)
            it.putString(SPOT, spot.start())
            it.putString(PIECES, pieces.start())
            it.putString(NOTE, note.start())
        }

        private fun Bundle.toFields(): ItemFields? = ItemFields(
            name = getString(NAME) ?: return null,
            placeId = getString(PLACE) ?: return null,
            spot = getString(SPOT) ?: return null,
            pieces = getString(PIECES) ?: return null,
            note = getString(NOTE) ?: return null,
        )

        /** The stored content is within its limits, so the fields hold it as it is. */
        private fun ItemContent.toBundle(): Bundle = ItemFields.of(this).toBundle()

        private fun Bundle.toContent(): ItemContent? = toFields()?.let { ItemContent(it.name, it.placeId, it.spot, Pieces.of(it.pieces) ?: return null, it.note) }

        /** Of a typed text, Android keeps the first so many characters. It stops an app that gives it too much to keep. */
        private const val MOST_KEPT = 10_000

        /** The start of this text, in whole characters. */
        private fun String.start(): String = if (codePointCount(0, length) <= MOST_KEPT) this else substring(0, offsetByCodePoints(0, MOST_KEPT))
    }
}
