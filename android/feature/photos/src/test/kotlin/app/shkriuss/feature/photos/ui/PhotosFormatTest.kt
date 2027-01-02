package app.shkriuss.feature.photos.ui

import app.shkriuss.core.photos.files.AddProblem
import app.shkriuss.core.photos.files.Adding
import app.shkriuss.core.photos.files.FileBeingAdded
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.NotAdded
import app.shkriuss.feature.photos.AddedToAlbum
import app.shkriuss.feature.photos.AlbumProblem
import app.shkriuss.feature.photos.AlbumToDelete
import app.shkriuss.feature.photos.PhoneTime
import app.shkriuss.feature.photos.PhotosCount
import app.shkriuss.feature.photos.PhotosMessage
import app.shkriuss.feature.photos.TestPhotos
import app.shkriuss.feature.photos.TrashSquare
import app.shkriuss.feature.photos.clockTime
import app.shkriuss.feature.photos.context
import app.shkriuss.feature.photos.data.AlbumSquare
import app.shkriuss.feature.photos.data.PhotoSquare
import app.shkriuss.feature.photos.data.TrashedPhoto
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The lines, counts and dates of the screens of Photos, and what TalkBack reads for them (docs/apps/photos/spec.md, "Screens" and "TalkBack"). */
@RunWith(RobolectricTestRunner::class)
class PhotosFormatTest {
    private val format = formatIn(Locale.UK)

    private fun formatIn(locale: Locale, is24Hour: Boolean = true, today: LocalDate = december(26)) =
        PhotosFormat(context.resources, locale, PhoneTime(0, today, is24Hour, locale))

    private fun december(day: Int, year: Int = 2026): LocalDate = LocalDate.of(year, 12, day)

    private val christmas = clockTime("2026-12-24T14:05:12")

    private fun photo(type: String = "image/jpeg") = PhotoSquare("a", type, 5, christmas)

    private fun trashed(type: String, daysLeft: Int) = TrashSquare(TrashedPhoto("a", type, 5, christmas, trashedAt = 0), daysLeft)

    @Test
    fun aDayIsTodayYesterdayOrItsDate() {
        assertEquals("Today", format.day(december(26)))
        assertEquals("Yesterday", format.day(december(25)))
        assertEquals("Thursday 24 December", format.day(december(24)))
        assertEquals("24 December 2024", format.day(december(24, year = 2024)))
        assertEquals("One that a wrong clock put into the future", "Sunday 27 December", format.day(december(27)))
        val newYear = formatIn(Locale.UK, today = LocalDate.of(2027, 1, 1))
        assertEquals("Yesterday", newYear.day(december(31)))
        assertEquals("30 December 2026", newYear.day(december(30)))
        assertEquals("All of 24 December", format.allOf(december(24)))
        assertEquals("All of 24 December 2024", format.allOf(december(24, year = 2024)))
    }

    @Test
    fun talkBackReadsAPhotoAsOneItem() {
        assertEquals("Photo, 24 December 2026, 14:05", format.spoken(photo(), FileState.READY))
        assertEquals("Before the look at the photo, too", "Photo, 24 December 2026, 14:05", format.spoken(photo(), null))
        assertEquals("Video, 24 December 2026, 14:05", format.spoken(photo("video/mp4"), FileState.READY))
        assertEquals("Photo, December 24, 2026, 2:05 PM", formatIn(Locale.US, is24Hour = false).spoken(photo(), null).replace('\u202f', ' '))
        assertEquals("Photo, 24 December 2026, 14:05, 12 days left", format.spoken(trashed("image/png", 12), FileState.READY))
        assertEquals("Video, 24 December 2026, 14:05, Less than a day left", format.spoken(trashed("video/mp4", 0), null))
    }

    @Test
    fun aPhotoThatCannotBeOpenedSaysWhy() {
        val words = mapOf(
            FileState.NOT_ON_PHONE to "Not on this phone",
            FileState.KEYS_NOT_USABLE to "Photos cannot open its photos now. Open Recovery key in Settings.",
            FileState.NO_LONGER_OPENS to "This photo can no longer be opened",
            FileState.DAMAGED to "This photo is damaged",
        )
        words.forEach { (state, text) ->
            assertEquals("Photo, 24 December 2026, 14:05, $text", format.spoken(photo(), state))
            assertEquals("Photo, 24 December 2026, 14:05, $text, 1 day left", format.spoken(trashed("image/png", 1), state))
        }
        assertNull(format.cannotOpen(FileState.READY))
    }

    private fun album(photos: Int) = AlbumSquare("a", "Trips", photos, newest = null)

    private fun toDelete(photos: Int) = AlbumToDelete("a", "Trips", photos)

    @Test
    fun anAlbumSaysHowManyPhotosItShows() {
        assertEquals("214 photos", format.photosIn(album(214)))
        assertEquals("1 photo", format.photosIn(album(1)))
        assertEquals("Empty", format.photosIn(album(0)))
        assertEquals("Trips, album, 1,214 photos", format.spoken(album(1_214)))
        assertEquals("Trips, album, Empty", format.spoken(album(0)))
        assertEquals("Add 3 to an album", format.addToAlbumTitle(3))
    }

    @Test
    fun theQuestionBeforeAnAlbumIsDeletedSaysWhatStays() {
        val cannotUndo = "You cannot undo this, and restoring a backup here does not bring the album back."
        assertEquals("Delete the album “Trips”?", format.deleteTitle(toDelete(214)))
        assertEquals("Its 214 photos stay in Photos. $cannotUndo", format.deleteText(toDelete(214)))
        assertEquals("Its 1 photo stays in Photos. $cannotUndo", format.deleteText(toDelete(1)))
        assertEquals(cannotUndo, format.deleteText(toDelete(0)))
    }

    @Test
    fun aNameThatWasNotSavedSaysWhy() {
        val words = listOf(
            "Enter a name.",
            "Use at most 100 characters.",
            "There is already an album with this name.",
            "Photos keeps 1,000 albums.",
            "Could not save the name. Try again.",
        )
        assertEquals(words, AlbumProblem.entries.map(format::albumProblem))
    }

    @Test
    fun settingsAndTheTrashCountPhotosAndVideos() {
        assertEquals("1,204 photos and 37 videos, 12 GB", format.shownPhotos(PhotosCount(1_204, 37, 12_400_000_000)))
        assertEquals("1 photo, 2.4 MB", format.shownPhotos(PhotosCount(1, 0, 2_400_000)))
        assertEquals("1 video, 2.4 MB", format.shownPhotos(PhotosCount(0, 1, 2_400_000)))
        assertEquals("No photos", format.shownPhotos(PhotosCount()))
        assertEquals("In the trash: 14, 1.2 GB", format.inTheTrash(PhotosCount(13, 1, 1_200_000_000)))
        assertEquals("48 GB free on this phone", format.free(48_200_000_000))
        assertEquals("Photos erases what is here after 30 days.", format.trashNote())
    }

    @Test
    fun theQuestionBeforeAnEraseSaysWhatGoes() {
        val several = PhotosCount(2, 1, 24_000_000)
        assertEquals("Erase 2 photos and 1 video?", format.eraseTitle(several))
        assertEquals(
            "This erases 2 photos and 1 video, 24 MB. You cannot undo this, and restoring a backup here does not bring them back. " +
                "A backup you made before still holds them.",
            format.eraseText(several),
        )
        val one = PhotosCount(0, 1, 5)
        assertEquals("Erase 1 video?", format.eraseTitle(one))
        assertEquals(
            "This erases 1 video, 5 B. You cannot undo this, and restoring a backup here does not bring it back. A backup you made before still holds it.",
            format.eraseText(one),
        )
    }

    @Test
    fun theLineOfAddingSaysWhatHasToBeSaid() {
        assertEquals("Adding 3 of 1,000", format.adding(3, 1_000))
        assertEquals("50%", format.percent(0.506f))
        fun linesOf(line: Adding) = format.linesOf(line)
        assertEquals(listOf("Stopped. 3 of 12 were added."), linesOf(Adding(asked = 12, added = 3, isStopped = true)))
        assertEquals(listOf("Stopped. 1 of 12 was added."), linesOf(Adding(asked = 12, added = 1, isStopped = true)))
        assertEquals(
            listOf("Stopped. 3 of 12 were added.", "2 were here already", "1 was not added"),
            linesOf(Adding(asked = 12, added = 3, hereAlready = 2, isStopped = true, notAdded = listOf(NotAdded("a.jpg", AddProblem.EMPTY)))),
        )
        assertEquals(
            "Also of those that were here: the original may still be the only safe copy",
            listOf("5 are in Photos, but the phone could not confirm it. Keep the originals for now."),
            linesOf(Adding(asked = 5, added = 3, hereAlready = 2, isNotConfirmed = true)),
        )
        assertEquals(
            listOf("Photos takes 1,000 photos and videos at a time. 200 were not added."),
            linesOf(Adding(asked = 1_000, added = 1_000, tooManyPicked = 200)),
        )
        assertEquals(
            "Photos stopped while it added 300 photos and videos. Some may be missing. Add them again before you delete the originals. " +
                "Photos skips those it has.",
            format.interrupted(300),
        )
    }

    @Test
    fun theDialogOfWhatWasNotAddedSaysFirstWhatIsHere() {
        assertEquals("2 were not added", format.notAdded(2))
        assertEquals("9 added, 3 were here already", format.isHere(Adding(added = 9, hereAlready = 3)))
        assertEquals("9 added", format.isHere(Adding(added = 9)))
        assertNull(format.isHere(Adding(asked = 2)))
        assertNull("The line says that it is not sure", format.isHere(Adding(added = 9, isNotConfirmed = true)))
        assertNull("Nothing is said of them before the database is flushed", format.isHere(Adding(added = 9, now = FileBeingAdded(10))))
    }

    @Test
    fun everyProblemOfAPhotoHasItsWords() {
        val words = mapOf(
            AddProblem.TOO_LARGE to "Larger than 4 GB.",
            AddProblem.NO_ROOM to "Not enough room. Photos keeps 500 MB of the phone free.",
            AddProblem.INCOMPLETE to "It came incomplete. Try again.",
            AddProblem.NOT_READ to "Could not be read. Pick it again.",
            AddProblem.NOT_STORED to "Could not be saved. The phone may be full.",
            AddProblem.TOO_MANY to "Photos keeps 100,000 photos and videos.",
            AddProblem.KEYS_NOT_USABLE to "Photos cannot add photos now. Open Recovery key in Settings.",
            AddProblem.WRONG_TYPE to "Not a photo or a video.",
            AddProblem.EMPTY to "The file is empty.",
        )
        assertEquals(AddProblem.entries.toSet(), words.keys)
        words.forEach { (problem, text) -> assertEquals(text, format.addProblem(problem)) }
    }

    @Test
    fun theSnackbarsSayHowMany() {
        val photos = TestPhotos()
        try {
            val album = photos.album("Trips")
            val ids = List(3) { photos.photo(album = album) }
            val removed = PhotosMessage.Removed(checkNotNull(runBlocking { photos.repository.removeFromAlbum(album, ids) }))
            val trashed = PhotosMessage.Trashed(photos.trash(ids[0]))
            assertEquals("3 removed from Trips", format.message(removed))
            assertEquals("1 photo moved to the trash", format.message(trashed))
            assertEquals("Could not change your photos. Try again.", format.message(PhotosMessage.NotUndone(trashed.undo)))
        } finally {
            photos.close()
        }
        assertEquals("Could not change your photos. Try again.", format.message(PhotosMessage.NotChanged))
        assertEquals("3 restored", format.message(PhotosMessage.Restored(3)))
        assertEquals("12 added", format.message(PhotosMessage.Added(12, 0)))
        assertEquals("9 added, 3 were here already", format.message(PhotosMessage.Added(9, 3)))
        assertEquals("12 were here already", format.message(PhotosMessage.Added(0, 12)))
        assertEquals("3 added to Trips", format.message(PhotosMessage.InAlbum(AddedToAlbum("Trips", 3, 0))))
        assertEquals("2 added to Trips, 1 was there already", format.message(PhotosMessage.InAlbum(AddedToAlbum("Trips", 2, 1))))
        assertEquals("3 were in Trips already", format.message(PhotosMessage.InAlbum(AddedToAlbum("Trips", 0, 3))))
    }
}
