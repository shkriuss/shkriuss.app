package app.shkriuss.feature.photos

import java.time.LocalDate

/** What a screen has of its data. */
enum class Loading {
    /** The first read is not in. */
    WAITS,

    /** What shows is what is stored. */
    DONE,

    /** The database cannot be read: "Could not open your photos." It is tried again until it can. */
    FAILED,
}

/** Photos under their days, and which of them are chosen: the timeline, or an open album (docs/apps/photos/spec.md, "Photos, the timeline" and "Albums"). */
data class PhotosShown(
    /** Whether [photos] can show. */
    val loading: Loading = Loading.WAITS,
    /** The shown photos, by day. */
    val photos: PhotoDays = PhotoDays(emptyList()),
    /** The `id`s of the photos that are chosen. Something is chosen while it is not empty. */
    val chosen: Set<String> = emptySet(),
) {
    /** True while a tap on a photo chooses it or leaves it out. */
    val isChoosing: Boolean get() = chosen.isNotEmpty()

    /** True if all photos of [day] are chosen. */
    fun isChosen(day: PhotoDay): Boolean = day.photos.all { it.id in chosen }

    /** The same after another [read]. What went away is chosen no more, also if an Undo brings it back. */
    internal fun after(read: Result<PhotoDays>): PhotosShown {
        val photos = read.getOrElse { return PhotosShown(Loading.FAILED) }
        val stillChosen = if (isChoosing) photos.ids().filterTo(HashSet()) { it in chosen } else emptySet()
        return PhotosShown(Loading.DONE, photos, stillChosen)
    }

    /** The photo [id] is chosen, or left out if it was. */
    internal fun choosing(id: String): PhotosShown = when (id) {
        in chosen -> copy(chosen = chosen - id)
        in photos.ids() -> copy(chosen = chosen + id)
        else -> this
    }

    /** All photos of [date] are chosen, or left out if they all were. */
    internal fun choosingDay(date: LocalDate): PhotosShown {
        val day = photos.days.find { it.date == date } ?: return this
        val ids = day.photos.mapTo(HashSet()) { it.id }
        return copy(chosen = if (isChosen(day)) chosen - ids else chosen + ids)
    }

    /** Every photo is chosen. */
    internal fun choosingAll(): PhotosShown = copy(chosen = photos.ids().toHashSet())

    /** Nothing is chosen. */
    internal fun choosingNone(): PhotosShown = copy(chosen = emptySet())

    /** Nothing is chosen, if [done] was: what was chosen since stays. */
    internal fun choosingNoneAfter(done: Set<String>): PhotosShown = if (chosen == done) choosingNone() else this

    private fun PhotoDays.ids(): Sequence<String> = days.asSequence().flatMap { it.photos }.map { it.id }
}

/** What chooses in [PhotosShown], in the timeline as in an open album. */
interface PhotosChooser {
    /** A long press on the photo [id], or a tap on it while something is chosen: it is chosen, or left out if it was. */
    fun choose(id: String)

    /** The check of a day: all photos of [date] are chosen, or left out if they all were. */
    fun chooseDay(date: LocalDate)

    /** **Choose all**. */
    fun chooseAll()

    /** **Cancel** of the choosing, Back, and the end of it when something is done with the chosen photos. */
    fun endChoosing()

    /**
     * The end of it once something was done with the photos [done], which can
     * take seconds with thousands of them. If others are chosen by then, they
     * stay chosen.
     */
    fun endChoosingAfter(done: Set<String>)
}
