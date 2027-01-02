package app.shkriuss.feature.photos.ui

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalResources
import app.shkriuss.core.design.ShkSizeFormat
import app.shkriuss.core.design.shkDateTimeFormatter
import app.shkriuss.core.photos.files.AddProblem
import app.shkriuss.core.photos.files.Adding
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.TrashAge
import app.shkriuss.feature.photos.AddedToAlbum
import app.shkriuss.feature.photos.AlbumNames
import app.shkriuss.feature.photos.AlbumProblem
import app.shkriuss.feature.photos.AlbumToDelete
import app.shkriuss.feature.photos.ClockTime
import app.shkriuss.feature.photos.PhoneTime
import app.shkriuss.feature.photos.PhotosCount
import app.shkriuss.feature.photos.PhotosLimits
import app.shkriuss.feature.photos.PhotosMessage
import app.shkriuss.feature.photos.R
import app.shkriuss.feature.photos.TrashSquare
import app.shkriuss.feature.photos.data.AlbumSquare
import app.shkriuss.feature.photos.data.PhotoSquare
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Every line, count, size and date that the screens of Photos show, and the
 * words TalkBack reads for them (docs/apps/photos/spec.md, "Screens",
 * "Limits, defaults and units" and "TalkBack"). Counts are in the phone's
 * number format and dates in its language. The time of a photo is a clock
 * time, so no time zone changes it.
 *
 * It is plain code, so the rules are tested without a screen.
 */
class PhotosFormat(private val resources: Resources, private val locale: Locale, time: PhoneTime) {
    /** The phone's date. */
    val today: LocalDate = time.today

    private val numbers = NumberFormat.getIntegerInstance(locale)
    private val sizes = ShkSizeFormat(resources, locale)
    private val dayOfWeek = shkDateTimeFormatter(locale, "EEEEdMMMM")
    private val dayOfYear = shkDateTimeFormatter(locale, "dMMMM")
    private val date = shkDateTimeFormatter(locale, "dMMMMy")
    private val clock = shkDateTimeFormatter(locale, if (time.is24Hour) "Hm" else "hm")

    private fun number(count: Int): String = numbers.format(count.toLong())

    // The timeline.

    /** The heading of the photos of [day]: "Today", "Yesterday", "Thursday 24 December", or "24 December 2024" when it is not this year. */
    fun day(day: LocalDate): String = when {
        day == today -> text(R.string.photos_today)
        day == today.minusDays(1) -> text(R.string.photos_yesterday)
        day.year == today.year -> dayOfWeek.format(day)
        else -> date.format(day)
    }

    /** The check of [day], as TalkBack reads it: "All of 24 December". */
    fun allOf(day: LocalDate): String = text(R.string.photos_all_of_a_day, (if (day.year == today.year) dayOfYear else date).format(day))

    /** A photo as TalkBack reads it: "Photo, 24 December 2026, 14:05", and why it cannot be opened. */
    fun spoken(photo: PhotoSquare, state: FileState?): String = spoken(spokenParts(photo.isVideo, photo.takenAt, state))

    /** A photo of the trash as TalkBack reads it, with the days it has left. */
    fun spoken(square: TrashSquare, state: FileState?): String =
        spoken(spokenParts(square.photo.isVideo, square.photo.takenAt, state) + daysLeft(square.daysLeft))

    private fun spokenParts(isVideo: Boolean, takenAt: Long, state: FileState?): List<String> {
        val taken = ClockTime.dateTimeOf(takenAt)
        val kind = text(if (isVideo) R.string.photos_spoken_video else R.string.photos_spoken_photo)
        return listOfNotNull(kind, date.format(taken), clock.format(taken), cannotOpen(state))
    }

    private fun spoken(parts: List<String>): String = parts.reduce { line, next -> text(R.string.photos_spoken_parts, line, next) }

    /** Why a photo cannot be opened, or null if it can, or if that is not known yet. */
    fun cannotOpen(state: FileState?): String? = when (state) {
        null, FileState.READY -> null
        FileState.NOT_ON_PHONE -> text(R.string.photos_not_on_phone)
        FileState.KEYS_NOT_USABLE -> text(R.string.photos_keys_not_usable)
        FileState.NO_LONGER_OPENS -> text(R.string.photos_no_longer_opens)
        FileState.DAMAGED -> text(R.string.photos_damaged)
    }

    /** "3 chosen", while some are chosen. */
    fun chosen(photos: Int): String = counted(R.plurals.photos_chosen_count, photos)

    // Albums.

    /** "214 photos" or "Empty", under the name of [album]. */
    fun photosIn(album: AlbumSquare): String =
        if (album.photos == 0) text(R.string.photos_no_photos_in_album) else counted(R.plurals.photos_photo_count, album.photos)

    /** An album as TalkBack reads it: "Trips, album, 214 photos". */
    fun spoken(album: AlbumSquare): String = text(R.string.photos_spoken_album, album.name, photosIn(album))

    /** Why the name of an album was not saved. */
    fun albumProblem(problem: AlbumProblem): String = when (problem) {
        AlbumProblem.EMPTY -> text(R.string.photos_name_missing)
        AlbumProblem.TOO_LONG -> counted(R.plurals.photos_name_too_long, AlbumNames.MOST)
        AlbumProblem.TAKEN -> text(R.string.photos_name_taken)
        AlbumProblem.TOO_MANY -> counted(R.plurals.photos_too_many_albums, PhotosLimits.MOST_ALBUMS)
        AlbumProblem.NOT_SAVED -> text(R.string.photos_name_not_saved)
    }

    /** "Delete the album “Trips”?" */
    fun deleteTitle(album: AlbumToDelete): String = text(R.string.photos_delete_question, album.name)

    /** "Its 214 photos stay in Photos. You cannot undo this, and …". Of an empty album only the second. */
    fun deleteText(album: AlbumToDelete): String {
        val cannotUndo = text(R.string.photos_delete_text)
        if (album.photos == 0) return cannotUndo
        return text(R.string.photos_two_sentences, counted(R.plurals.photos_delete_photos_stay, album.photos), cannotUndo)
    }

    /** "Add 3 to an album". */
    fun addToAlbumTitle(photos: Int): String = counted(R.plurals.photos_add_to_an_album, photos)

    // Trash and Settings.

    /** "Photos erases what is here after 30 days." */
    fun trashNote(): String = counted(R.plurals.photos_trash_note, TimeUnit.MILLISECONDS.toDays(TrashAge.MILLIS).toInt())

    /** "12 days left" or "Less than a day left". */
    fun daysLeft(days: Int): String = if (days == 0) text(R.string.photos_less_than_a_day) else counted(R.plurals.photos_days_left, days)

    /** "Erase 3 photos?" */
    fun eraseTitle(photos: PhotosCount): String = text(R.string.photos_erase_question, count(photos))

    /** "This erases 2 photos and 1 video, 24 MB. You cannot undo this, and …". */
    fun eraseText(photos: PhotosCount): String = text(
        R.string.photos_two_sentences,
        text(R.string.photos_erase_photos, count(photos), sizes.shown(photos.bytes)),
        resources.getQuantityString(R.plurals.photos_erase_text, photos.count),
    )

    /** "1,204 photos and 37 videos, 12.4 GB", or "No photos". */
    fun shownPhotos(photos: PhotosCount): String =
        if (photos.count == 0) text(R.string.photos_no_photos) else text(R.string.photos_count_and_size, count(photos), sizes.shown(photos.bytes))

    /** "In the trash: 14, 1.2 GB". */
    fun inTheTrash(photos: PhotosCount): String = text(R.string.photos_in_the_trash, number(photos.count), sizes.shown(photos.bytes))

    /** "48 GB free on this phone". */
    fun free(bytes: Long): String = text(R.string.photos_free, sizes.shown(bytes))

    /** "3 photos", "1 video" or "2 photos and 1 video". */
    private fun count(photos: PhotosCount): String {
        val pictures = counted(R.plurals.photos_photo_count, photos.pictures)
        val videos = counted(R.plurals.photos_video_count, photos.videos)
        return when {
            photos.videos == 0 -> pictures
            photos.pictures == 0 -> videos
            else -> text(R.string.photos_photos_and_videos, pictures, videos)
        }
    }

    // Adding.

    /** "Adding 3 of 12". */
    fun adding(number: Int, asked: Int): String = text(R.string.photos_adding, number(number), number(asked))

    /** [fraction], from 0 to 1, as a whole percent, which TalkBack reads for the bar. */
    fun percent(fraction: Float): String =
        NumberFormat.getPercentInstance(locale).format((fraction.coerceIn(0f, 1f) * PERCENT).toInt() / PERCENT)

    /** What the line of adding says once nothing is added any more, each on a line of its own. */
    fun linesOf(line: Adding): List<String> = buildList {
        if (line.isStopped) {
            add(resources.getQuantityString(R.plurals.photos_stopped, line.added, number(line.added), number(line.asked)))
            if (line.hereAlready > 0) add(counted(R.plurals.photos_were_here, line.hereAlready))
        }
        if (line.isNotConfirmed) add(counted(R.plurals.photos_not_confirmed, line.added + line.hereAlready))
        if (line.tooManyPicked > 0) {
            val most = counted(R.plurals.photos_at_a_time, PhotosLimits.MOST_OF_A_PICK)
            add(text(R.string.photos_two_sentences, most, counted(R.plurals.photos_too_many_picked, line.tooManyPicked)))
        }
        if (line.notAdded.isNotEmpty()) add(notAdded(line.notAdded.size))
    }

    /** "2 were not added". */
    fun notAdded(photos: Int): String = counted(R.plurals.photos_not_added, photos)

    /** What the dialog of **Show** says first: "9 added, 3 were here already". Null if there were none, and until the phone confirmed them. */
    fun isHere(line: Adding): String? {
        val isConfirmed = !line.isRunning && !line.isNotConfirmed
        return if (isConfirmed && line.added + line.hereAlready > 0) added(line.added, line.hereAlready) else null
    }

    /** "Photos stopped while it added 300 photos and videos. …" */
    fun interrupted(photos: Int): String = counted(R.plurals.photos_interrupted, photos)

    /** Why a photo or a video was not added. */
    fun addProblem(problem: AddProblem): String = when (problem) {
        AddProblem.TOO_LARGE -> text(R.string.photos_too_large, sizes.shown(PhotosLimits.MOST_BYTES))
        AddProblem.NO_ROOM -> text(R.string.photos_no_room, sizes.shown(PhotosLimits.KEEP_FREE_BYTES))
        AddProblem.INCOMPLETE -> text(R.string.photos_incomplete)
        AddProblem.NOT_READ -> text(R.string.photos_not_read)
        AddProblem.NOT_STORED -> text(R.string.photos_not_stored)
        AddProblem.TOO_MANY -> counted(R.plurals.photos_too_many, PhotosLimits.MOST_PHOTOS)
        AddProblem.KEYS_NOT_USABLE -> text(R.string.photos_cannot_add_now)
        AddProblem.WRONG_TYPE -> text(R.string.photos_wrong_type)
        AddProblem.EMPTY -> text(R.string.photos_empty_file)
    }

    // The snackbar.

    /** The words of the snackbar [message]. */
    fun message(message: PhotosMessage): String = when (message) {
        is PhotosMessage.Trashed -> counted(R.plurals.photos_trashed, message.undo.count)
        is PhotosMessage.Removed -> counted(R.plurals.photos_removed, message.undo.count, message.undo.album)
        // The same words, and Undo with the first: the press can be tried again.
        is PhotosMessage.NotUndone, PhotosMessage.NotChanged -> text(R.string.photos_could_not_change)
        is PhotosMessage.InAlbum -> inAlbum(message.added)
        is PhotosMessage.Restored -> counted(R.plurals.photos_restored, message.count)
        is PhotosMessage.Added -> added(message.added, message.hereAlready)
    }

    /** "12 added", "9 added, 3 were here already" or "12 were here already". */
    private fun added(added: Int, hereAlready: Int): String = when {
        hereAlready == 0 -> counted(R.plurals.photos_added, added)
        added == 0 -> counted(R.plurals.photos_were_here, hereAlready)
        else -> text(R.string.photos_two_parts, counted(R.plurals.photos_added, added), counted(R.plurals.photos_were_here, hereAlready))
    }

    /** "3 added to Trips", "2 added to Trips, 1 was there already", or "3 were in Trips already". */
    private fun inAlbum(album: AddedToAlbum): String {
        if (album.added == 0) return counted(R.plurals.photos_were_in_album, album.wereThere, album.name)
        val added = counted(R.plurals.photos_added_to_album, album.added, album.name)
        return if (album.wereThere == 0) added else text(R.string.photos_two_parts, added, counted(R.plurals.photos_were_there, album.wereThere))
    }

    /** The words of [plural] for [count], which stands first in them, in the phone's format, and then [more]. */
    private fun counted(@PluralsRes plural: Int, count: Int, vararg more: String): String = resources.getQuantityString(plural, count, number(count), *more)

    private fun text(@StringRes words: Int, vararg parts: String): String = resources.getString(words, *parts)

    private companion object {
        const val PERCENT = 100.0
    }
}

/** The [PhotosFormat] of the phone's language, date and clock, made again when one of them changes. */
@Composable
internal fun rememberPhotosFormat(models: PhotosModels): PhotosFormat {
    val resources = LocalResources.current
    val configuration = LocalConfiguration.current
    val time by models.time.collectAsState()
    return remember(resources, configuration, time) { PhotosFormat(resources, configuration.locales[0], time) }
}
