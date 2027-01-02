package app.shkriuss.feature.drive.ui

import app.shkriuss.core.photos.files.AddProblem
import app.shkriuss.core.photos.files.Adding
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.photos.files.NotAdded
import app.shkriuss.feature.drive.DetailsScreen
import app.shkriuss.feature.drive.DriveItem
import app.shkriuss.feature.drive.DriveMessage
import app.shkriuss.feature.drive.EraseQuestion
import app.shkriuss.feature.drive.FIRST_LEVEL
import app.shkriuss.feature.drive.FileTotals
import app.shkriuss.feature.drive.MoveProblem
import app.shkriuss.feature.drive.NameProblem
import app.shkriuss.feature.drive.Restored
import app.shkriuss.feature.drive.TrashRow
import app.shkriuss.feature.drive.TrashUndo
import app.shkriuss.feature.drive.TrashedItem
import app.shkriuss.feature.drive.context
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The lines, counts and dates of Drive's screens, and what TalkBack reads for them (docs/apps/drive/spec.md, "Screens" and "TalkBack"). */
@RunWith(RobolectricTestRunner::class)
class DriveFormatTest {
    private val format = formatIn(Locale.UK)

    private fun formatIn(locale: Locale, zone: ZoneId = ZoneOffset.UTC, is24Hour: Boolean = true) =
        DriveFormat(context.resources, locale, PhoneTime(zone, is24Hour))

    private val november = LocalDateTime.of(2026, 11, 16, 23, 5).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun file(type: String = "image/jpeg", size: Long = 2_400_000, path: List<String>? = null) =
        DriveItem("a", "ticket.jpg", FIRST_LEVEL, november, type, size, path = path)

    private fun folder(items: Int) = DriveItem("b", "Trip", FIRST_LEVEL, november, mimeType = null, items = items)

    private fun trashed(type: String?, files: FileTotals, daysLeft: Int) = TrashRow(TrashedItem("a", "ticket.jpg", 0, type, files), daysLeft)

    @Test
    fun aRowSaysTheSizeAndTheDay() {
        assertEquals("2.4 MB · 16 Nov 2026", format.line(file(), FileState.READY))
        assertEquals("Before the look at the file, too", "2.4 MB · 16 Nov 2026", format.line(file(), null))
        assertEquals("12 items", format.line(folder(12), null))
        assertEquals("1 item", format.line(folder(1), null))
        assertEquals("Empty", format.line(folder(0), null))
        assertEquals("1,204 items", format.line(folder(1_204), null))
    }

    @Test
    fun aFileThatDoesNotOpenSaysWhyInPlaceOfItsSize() {
        val words = mapOf(
            FileState.NOT_ON_PHONE to "Not on this phone",
            FileState.KEYS_NOT_USABLE to "Drive cannot open its files now. Open Recovery key in Settings.",
            FileState.NO_LONGER_OPENS to "This file can no longer be opened",
            FileState.DAMAGED to "This file is damaged",
        )
        words.forEach { (state, text) ->
            assertEquals(text, format.line(file(), state))
            assertEquals(text, format.openFileLine(file(), state))
            assertEquals("ticket.jpg, picture, $text", format.spoken(file(), state))
        }
        assertNull(format.cannotOpen(FileState.READY))
    }

    @Test
    fun talkBackReadsEachPartInFull() {
        assertEquals("ticket.jpg, picture, 2.4 megabytes, added 16 November 2026", format.spoken(file(), FileState.READY))
        assertEquals("Trip, folder, 12 items", format.spoken(folder(12), null))
        assertEquals("Trip, folder, Empty", format.spoken(folder(0), null))
        assertEquals(
            "ticket.jpg, picture, 2.4 megabytes, added 16 November 2026, Files / Trips / 2026",
            format.spoken(file(path = listOf("Trips", "2026")), FileState.READY),
        )
        val kinds = mapOf("video/mp4" to "video", "audio/mp4" to "sound", "text/plain" to "text", "application/pdf" to "PDF document", "application/zip" to "file")
        kinds.forEach { (type, word) -> assertEquals("ticket.jpg, $word, 2.4 megabytes, added 16 November 2026", format.spoken(file(type), FileState.READY)) }
        assertEquals("ticket.jpg, 2.4 megabytes, 12 days left", format.spoken(trashed("image/jpeg", FileTotals(1, 2_400_000), 12)))
        assertEquals("ticket.jpg, 14 files, 1.2 gigabytes, 1 day left", format.spoken(trashed(null, FileTotals(14, 1_200_000_000), 1)))
        assertEquals("ticket.jpg, No files, Less than a day left", format.spoken(trashed(null, FileTotals(), 0)))
    }

    @Test
    fun anOpenFileSaysItsKindAndItsSize() {
        val kinds = mapOf(
            "image/jpeg" to "Picture",
            "video/mp4" to "Video",
            "audio/mp4" to "Sound",
            "text/plain" to "Text",
            "application/pdf" to "PDF document",
            "application/zip" to "application/zip",
        )
        kinds.forEach { (type, word) -> assertEquals("$word · 2.4 MB", format.openFileLine(file(type), FileState.READY)) }
    }

    @Test
    fun detailsOfAFileAndOfAFolder() {
        val changed = LocalDateTime.of(2024, 2, 29, 14, 5).toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals(
            listOf("ticket.jpg", "Picture", "2.4 MB", "Added 16 November 2026, 23:05", "Changed 29 February 2024, 14:05", "Files / Trips"),
            format.details(DetailsScreen(file(), listOf("Trips"), FileTotals(1, 2_400_000), changed)),
        )
        assertEquals(
            listOf("ticket.jpg", "Picture", "2.4 MB", "Added 16 November 2026, 23:05", "Files"),
            format.details(DetailsScreen(file(), emptyList(), FileTotals(1, 2_400_000))),
        )
        assertEquals(
            listOf("Trip", "Folder", "14 files, 1.2 GB", "Made 16 November 2026, 23:05", "Files"),
            format.details(DetailsScreen(folder(0), emptyList(), FileTotals(14, 1_200_000_000))),
        )
        assertEquals("No files", format.details(DetailsScreen(folder(0), emptyList(), FileTotals()))[2])
    }

    @Test
    fun theZoneTheClockAndTheLanguageAreThoseOfThePhone() {
        val inTbilisi = formatIn(Locale.US, ZoneId.of("Asia/Tbilisi"), is24Hour = false)
        assertEquals("2.4 MB · Nov 17, 2026", inTbilisi.line(file(), FileState.READY))
        assertEquals("Added November 17, 2026, 3:05 AM", inTbilisi.details(DetailsScreen(file(), emptyList(), FileTotals())).let { it[3].replace('\u202F', ' ') })
        val german = formatIn(Locale.GERMANY)
        assertEquals("2,4 MB · 16. Nov. 2026", german.line(file(), FileState.READY))
        assertEquals("1.204 items", german.line(folder(1_204), null))
    }

    @Test
    fun theTrash() {
        assertEquals("2.4 MB · 12 days left", format.line(trashed("image/jpeg", FileTotals(1, 2_400_000), 12)))
        assertEquals("14 files, 1.2 GB · 1 day left", format.line(trashed(null, FileTotals(14, 1_200_000_000), 1)))
        assertEquals("No files · Less than a day left", format.line(trashed(null, FileTotals(), 0)))
        assertEquals("Drive erases what is here after 30 days.", format.trashNote())
    }

    @Test
    fun theQuestionBeforeAnErase() {
        fun question(items: Int, files: FileTotals) = EraseQuestion((1..items).mapTo(HashSet()) { "$it" }, files)
        val many = question(3, FileTotals(214, 3_200_000_000))
        assertEquals("Erase 3 items?", format.eraseTitle(many))
        assertEquals(
            "This erases 214 files, 3.2 GB. You cannot undo this, and restoring a backup here does not bring them back. A backup you made before still holds them.",
            format.eraseText(many),
        )
        val one = question(1, FileTotals(1, 5))
        assertEquals("Erase 1 item?", format.eraseTitle(one))
        assertEquals(
            "This erases 1 file, 5 B. You cannot undo this, and restoring a backup here does not bring it back. A backup you made before still holds it.",
            format.eraseText(one),
        )
        assertEquals(
            "You cannot undo this, and restoring a backup here does not bring it back. A backup you made before still holds it.",
            format.eraseText(question(1, FileTotals())),
        )
    }

    @Test
    fun theLimitsAreSaidWithTheirNumbers() {
        assertEquals("Use at most 255 characters.", format.nameProblem(NameProblem.TOO_LONG))
        assertEquals("Drive keeps 5,000 folders.", format.nameProblem(NameProblem.TOO_MANY))
        assertEquals("Folders go 20 levels deep. Choose another place.", format.nameProblem(NameProblem.TOO_DEEP))
        assertEquals("Folders go 20 levels deep. Choose another place.", format.moveProblem(MoveProblem.TOO_DEEP))
        assertEquals("Larger than 4 GB.", format.addProblem(AddProblem.TOO_LARGE))
        assertEquals("Not enough room. Drive keeps 500 MB of the phone free.", format.addProblem(AddProblem.NO_ROOM))
        assertEquals("Drive keeps 50,000 files.", format.addProblem(AddProblem.TOO_MANY))
    }

    @Test
    fun everyProblemHasWordsOfItsOwn() {
        fun areDifferent(words: List<String>) = assertEquals(words.size, words.toSet().size)
        areDifferent(NameProblem.entries.map(format::nameProblem))
        areDifferent(MoveProblem.entries.map(format::moveProblem))
        // Drive never gives the other two.
        areDifferent((AddProblem.entries - AddProblem.WRONG_TYPE - AddProblem.EMPTY).map(format::addProblem))
        areDifferent((CopyResult.entries - CopyResult.BUSY).map { format.message(DriveMessage.Copied(it)) } + format.message(DriveMessage.CopyStopped))
    }

    @Test
    fun whatTheLineOfAddingSaysAtItsEnd() {
        assertEquals("Adding 3 of 1,000", format.adding(3, 1_000))
        assertEquals("49%", format.percent(0.499f))
        assertEquals("100%", format.percent(1.5f))
        val notAdded = List(2) { NotAdded("$it", AddProblem.NOT_READ) }
        assertEquals(listOf("2 files were not added"), format.linesOf(Adding(asked = 3, added = 1, notAdded = notAdded)))
        assertEquals(listOf("1 file was not added"), format.linesOf(Adding(asked = 3, added = 2, notAdded = notAdded.take(1))))
        assertEquals(
            listOf("Stopped. 3 of 12 files were added.", "2 files were not added"),
            format.linesOf(Adding(asked = 12, added = 3, notAdded = notAdded, isStopped = true)),
        )
        assertEquals(
            listOf("12 files were added, but the phone could not confirm it. Keep the originals for now."),
            format.linesOf(Adding(asked = 12, added = 12, isNotConfirmed = true)),
        )
        assertEquals(
            listOf("Drive takes 1,000 files at a time. 24 files were not added."),
            format.linesOf(Adding(asked = 1_000, added = 1_000, tooManyPicked = 24)),
        )
        assertEquals(
            "Drive stopped while it added 300 files. Some may be missing. Look for them here before you delete the originals.",
            format.interrupted(300),
        )
    }

    @Test
    fun theSnackbar() {
        val undo = TrashUndo(mapOf("a" to 1, "b" to 2, "c" to 3))
        assertEquals("3 items moved to the trash", format.message(DriveMessage.Trashed(undo)))
        assertEquals("Could not change your files. Try again.", format.message(DriveMessage.NotUndone(undo)))
        assertEquals("Could not change your files. Try again.", format.message(DriveMessage.NotChanged))
        assertEquals("3 items moved to Trips", format.message(DriveMessage.ItemsMoved(3, "Trips")))
        assertEquals("1 item moved to Files", format.message(DriveMessage.ItemsMoved(1, "")))
        assertEquals("Restored to Trips", format.message(DriveMessage.ItemsRestored(Restored(3, "Trips"))))
        assertEquals("Restored to Files", format.message(DriveMessage.ItemsRestored(Restored(1, ""))))
        assertEquals("Restored", format.message(DriveMessage.ItemsRestored(Restored(3, null))))
        assertEquals("12 files added", format.message(DriveMessage.FilesAdded(12)))
        assertEquals("Copy saved", format.message(DriveMessage.Copied(CopyResult.SAVED)))
    }

    /** A name can hold what Android's formats read as their own. */
    @Test
    fun aNameIsShownAsItIs() {
        assertEquals("1 item moved to 100%1\$s", format.message(DriveMessage.ItemsMoved(1, "100%1\$s")))
        assertEquals("Files / 5% / %s", format.path(listOf("5%", "%s")))
    }
}
