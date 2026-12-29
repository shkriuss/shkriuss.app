package app.shkriuss.core.photos

import app.shkriuss.core.photos.files.FileSize
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.NewFile

/** What a form does now to get photos. It does one thing at a time. */
enum class PhotoStep {
    /** Nothing. */
    NONE,

    /** The camera is open, after **Take a photo**. */
    CAMERA,

    /** The photo picker is open, after **Choose photos**. */
    PICKER,

    /** The photo that the camera took is being made. */
    MAKING_TAKEN,

    /** The photos that the user chose are being made, one after the other. */
    MAKING_CHOSEN,
    ;

    /** True while a photo is being made. */
    val isMaking: Boolean
        get() = this == MAKING_TAKEN || this == MAKING_CHOSEN
}

/** One photo of an open form. */
data class FormPhoto(
    /** Its `id`. */
    val id: String,
    /** The JPEG's length in bytes. */
    val size: Long,
    /** True for a new photo of the form. */
    val isNew: Boolean,
    /** Whether it can be opened, or null while that is read: it shows no image then. */
    val state: FileState?,
)

/**
 * The photos of one open form, from its opening until its Save wrote them
 * or it closed. [PhotoQueue] changes them. The app makes one to open its
 * form with.
 */
data class PhotosInForm(
    /** Which opening of a form this is. No two forms of one [PhotoQueue] have the same number, also if they hold the same values. */
    val opening: Int,
    /** The `id` of what the photos belong to, such as a meal, or null for a new one. */
    val ownerId: String?,
    /** The stored photos of the owner, in photo order, or null while they are not known: they were not read yet, or cannot be read. */
    val stored: List<FileSize>?,
    /** The stored photos that the user removed in the form. They go with its Save. */
    val removed: Set<String> = emptySet(),
    /** The new photos, in the order they were made. Each has its stream, and no record yet. */
    val new: List<NewFile> = emptyList(),
    /** True after Android stopped the app and took the new photos of this form with it, until one is added again. */
    val areLost: Boolean = false,
    /** What the form does now. [PhotoStep.PICKER] for a form that comes back after a stop while its picker is still open. */
    val step: PhotoStep = PhotoStep.NONE,
    /** True while Save writes: nothing changes then. */
    val isFrozen: Boolean = false,
    /** The `id` of the photo that the photo view shows, or null while it is closed. */
    val viewed: String? = null,
    /** The capture file of this form, while its camera has it or a photo is being made from it. [PhotoQueue] sets it. */
    internal val capture: CaptureFile? = null,
) {
    /**
     * The photos that the form shows: the stored ones without those removed,
     * then the new ones. A photo whose record a Save has just written can be
     * both for a moment, and shows once. None while the stored ones are not
     * known: the form says then that it cannot read them.
     */
    val shown: List<FormPhoto> by lazy {
        val kept = stored?.filter { it.id !in removed } ?: return@lazy emptyList()
        val all = kept.map { FormPhoto(it.id, it.size, isNew = false, state = null) } + new.map { FormPhoto(it.id, it.size, isNew = true, state = null) }
        all.distinctBy { it.id }
    }

    /** The index in [shown] of the photo that the photo view shows, or null while it is closed. */
    val viewedIndex: Int?
        get() = shown.indexOfFirst { it.id == viewed }.takeIf { it >= 0 }

    /** True while a photo is on the way: the camera or the picker is open, or a photo is being made. No Save starts then. */
    val isAdding: Boolean
        get() = step != PhotoStep.NONE

    /**
     * True if a Save would add or remove a photo. A photo on the way does not
     * count, and it goes if the form closes: a form that asks before it loses
     * one looks at [isAdding] too.
     */
    val isChanged: Boolean
        get() = new.isNotEmpty() || removed.isNotEmpty()

    /** This with the photo view closed if its photo went: it does not open again by itself when that photo comes back. */
    internal fun settled(): PhotosInForm = if (viewed == null || stored == null || shown.any { it.id == viewed }) this else copy(viewed = null)

    /** This without the photo [id]: a stored one goes with the Save, a new one at once. The same if it does not show, or while Save writes. */
    internal fun without(id: String): PhotosInForm = when {
        isFrozen || shown.none { it.id == id } -> this
        new.any { it.id == id } -> copy(new = new.filter { it.id != id })
        else -> copy(removed = removed + id)
    }
}

/** What [PhotoQueue] holds: the photos of the open form, and the work that is not done. */
data class PhotoQueueState(
    /** The most photos that one owner has ([FormPhotoRecords.mostPhotos]). */
    val mostPhotos: Int,
    /** The photos of the open form, or null while none is open. */
    val form: PhotosInForm? = null,
    /** How much work is not done: photos being made, and new photos or a capture file that go. It can be of a form that closed. */
    val jobs: Int = 0,
) {
    /** How many more photos the owner takes, a photo being made counted. While its stored ones are not known, each is counted when it is made. */
    val freePlaces: Int
        get() = (mostPhotos - (form?.shown?.size ?: 0) - (if (form?.step?.isMaking == true) 1 else 0)).coerceAtLeast(0)

    /** True while a photo is on the way, or work of a form that closed is not done. */
    val isBusy: Boolean
        get() = jobs > 0 || form?.isAdding == true

    /**
     * True while the camera or the picker may open: one at a time, so that
     * at most one capture file, which is not encrypted, is there for this
     * window. None opens before each photo that is being made is done, also
     * one of a form that closed, and before each capture file that nothing
     * needs is gone.
     */
    val canAdd: Boolean
        get() = form != null && !form.isFrozen && !isBusy && freePlaces > 0
}
