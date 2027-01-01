package app.shkriuss.feature.drive

import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.core.photos.files.FileNames
import app.shkriuss.core.photos.files.NameText
import app.shkriuss.feature.drive.data.FileEntity
import app.shkriuss.feature.drive.data.FolderEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The limits of every value, and the numbers of names that are taken (docs/apps/drive/spec.md, "Names that are taken" and "Data"). */
class DriveRulesTest {
    private val fields = RecordFields(idOf(1), createdAt = 1, updatedAt = 2, deletedAt = null)
    private val deleted = fields.copy(deletedAt = 2)
    private val folder = FolderEntity(fields, 1, parentId = FIRST_LEVEL, name = "Trips", trashedAt = null)
    private val file = FileEntity(fields, 1, folderId = idOf(2), name = "ticket.jpg", mimeType = "image/jpeg", size = 5, modifiedAt = 0, trashedAt = null, wrappedKey = WRAPPED_KEY)

    @Test
    fun aTakenNameGetsTheFirstFreeNumber() {
        fun free(name: String, vararg taken: String, isFile: Boolean = true) = DriveNames.free(name, isFile, taken.map(NameText::keyOf).toSet())
        assertEquals("Trip.pdf", free("Trip.pdf"))
        assertEquals("Trip (2).pdf", free("Trip.pdf", "trip.PDF"))
        assertEquals("Trip (3).pdf", free("Trip.pdf", "Trip.pdf", "TRIP (2).pdf", "Trip (4).pdf"))
        assertEquals("Trip (2) (2).pdf", free("Trip (2).pdf", "Trip (2).pdf"))
        assertEquals("archive.tar (2).gz", free("archive.tar.gz", "archive.tar.gz"))
        assertEquals("A file that is all ending", ".hidden (2)", free(".hidden", ".hidden"))
        assertEquals("No ending", "notes (2)", free("notes", "notes"))
        assertEquals("v1.2 (2)", free("v1.2", "v1.2", isFile = false))
    }

    @Test
    fun aNameThatIsTooLongWithItsNumberIsCutBeforeIt() {
        val long = "🚲".repeat(251) + ".pdf"
        assertEquals("🚲".repeat(247) + " (2).pdf", DriveNames.free(long, isFile = true, setOf(NameText.keyOf(long))))
        val allEnding = "a." + "b".repeat(253)
        val numbered = DriveNames.free(allEnding, isFile = true, setOf(allEnding))
        assertEquals("a." + "b".repeat(249) + " (2)", numbered)
        assertTrue(FileNames.allows(numbered))
        // The cut can leave a space at the end, which the number keeps inside.
        val spaces = "a".repeat(250) + " bcde"
        assertTrue(FileNames.allows(DriveNames.free(spaces, isFile = false, setOf(spaces))))
    }

    @Test
    fun theKindOfAFileFollowsFromItsType() {
        val kinds = mapOf(
            "image/png" to FileKind.PICTURE,
            "video/mp4" to FileKind.VIDEO,
            "audio/mpeg" to FileKind.SOUND,
            "text/plain" to FileKind.TEXT,
            "application/json" to FileKind.TEXT,
            "application/xml" to FileKind.TEXT,
            "application/pdf" to FileKind.PDF,
            "application/zip" to FileKind.OTHER,
            "imagelike/png" to FileKind.OTHER,
        )
        assertEquals(kinds, kinds.mapValues { FileKind.of(it.key) })
    }

    @Test
    fun aFolderOutsideItsLimitsIsNotAllowed() {
        assertTrue(DriveRules.isAllowed(folder))
        assertTrue(DriveRules.isAllowed(folder.copy(parentId = idOf(2), trashedAt = RecordTimes.LAST_MILLIS)))
        listOf(
            folder.copy(parentId = "none"),
            folder.copy(parentId = idOf(1)),
            folder.copy(name = ""),
            folder.copy(name = "a/b"),
            folder.copy(trashedAt = -1),
            folder.copy(trashedAt = RecordTimes.LAST_MILLIS + 1),
        ).forEach { assertFalse("$it", DriveRules.isAllowed(it)) }
    }

    @Test
    fun aFileOutsideItsLimitsIsNotAllowed() {
        assertTrue(DriveRules.isAllowed(file))
        assertTrue(DriveRules.isAllowed(file.copy(folderId = FIRST_LEVEL, size = 4_000_000_000, modifiedAt = null, trashedAt = 0)))
        assertTrue(DriveRules.isAllowed(file.copy(size = 0, mimeType = "a/b", wrappedKey = WRAPPED_KEY.copyOf(50))))
        listOf(
            file.copy(folderId = idOf(2).uppercase().replace('1', 'A')),
            file.copy(name = " a"),
            file.copy(mimeType = "image/JPEG"),
            file.copy(mimeType = ""),
            file.copy(mimeType = "a/" + "b".repeat(126)),
            file.copy(size = -1),
            file.copy(size = 4_000_000_001),
            file.copy(modifiedAt = -1),
            file.copy(trashedAt = -1),
            file.copy(wrappedKey = WRAPPED_KEY.copyOf(49)),
            file.copy(wrappedKey = WRAPPED_KEY.copyOf(1_025)),
            file.copy(wrappedKey = WRAPPED_KEY.reversedArray()),
        ).forEach { assertFalse("$it", DriveRules.isAllowed(it)) }
    }

    @Test
    fun onlyADeletedRecordIsInTheWipedForm() {
        val wipedFolder = DriveRules.wiped(folder.copy(parentId = idOf(2), trashedAt = 1))
        assertEquals(FolderEntity(fields, 1, "", "", null), wipedFolder)
        val wipedFile = DriveRules.wiped(file.copy(trashedAt = 1))
        assertEquals(FileEntity(fields, 1, "", "", "", 0, null, null, ByteArray(0)), wipedFile)

        assertTrue(DriveRules.mayBeTaken(folder) && DriveRules.mayBeTaken(file))
        assertTrue(DriveRules.mayBeTaken(wipedFolder.copy(record = deleted)) && DriveRules.mayBeTaken(wipedFile.copy(record = deleted)))
        assertFalse(DriveRules.mayBeTaken(wipedFolder) || DriveRules.mayBeTaken(wipedFile))
        assertFalse(DriveRules.mayBeTaken(folder.copy(record = deleted)) || DriveRules.mayBeTaken(file.copy(record = deleted)))
        assertFalse("One value that was not wiped", DriveRules.mayBeTaken(wipedFile.copy(record = deleted, size = 5)))
    }
}
