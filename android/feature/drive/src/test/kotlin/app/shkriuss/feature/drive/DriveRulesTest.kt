package app.shkriuss.feature.drive

import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.feature.drive.data.FileEntity
import app.shkriuss.feature.drive.data.FolderEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The limits of every value, and the names and types that Drive makes (docs/apps/drive/spec.md, "Naming", "Names that are taken", "Adding files" and "Data"). */
class DriveRulesTest {
    private val fields = RecordFields(idOf(1), createdAt = 1, updatedAt = 2, deletedAt = null)
    private val deleted = fields.copy(deletedAt = 2)
    private val folder = FolderEntity(fields, 1, parentId = FIRST_LEVEL, name = "Trips", trashedAt = null)
    private val file = FileEntity(fields, 1, folderId = idOf(2), name = "ticket.jpg", mimeType = "image/jpeg", size = 5, modifiedAt = 0, trashedAt = null, wrappedKey = WRAPPED_KEY)

    @Test
    fun aNameIsStoredOnOneLineWithoutSpacesAtItsEnds() {
        assertEquals("a b  c", DriveNames.toStore("\u00A0 a\r\nb\n\tc\u3000"))
        assertEquals("a b c d", DriveNames.toStore("a\u0000b\u2028c\u0085d\u007F"))
        // What is no space to Android 15, and what is one to Android 17 only, is none here.
        assertEquals("\u200Ba\u180E", DriveNames.toStore("\u200Ba\u180E"))
        assertEquals("", DriveNames.toStore("\u2000\u200A \u202F\u205F\u1680"))
    }

    @Test
    fun whatIsNoNameIsSaid() {
        assertEquals(NameProblem.EMPTY, DriveNames.problemOf(" \n "))
        assertEquals(NameProblem.SLASH, DriveNames.problemOf("a/b"))
        assertEquals(NameProblem.DOTS, DriveNames.problemOf(" . "))
        assertEquals(NameProblem.DOTS, DriveNames.problemOf(".."))
        assertEquals(NameProblem.TOO_LONG, DriveNames.problemOf("a".repeat(256)))
        // 255 characters, of two chars each.
        assertNull(DriveNames.problemOf("🚲".repeat(255)))
        assertEquals(NameProblem.TOO_LONG, DriveNames.problemOf("🚲".repeat(256)))
        listOf("...", ".hidden", "a\\b", "x", " spaces go ").forEach { assertNull(it, DriveNames.problemOf(it)) }
    }

    @Test
    fun aStoredNameIsExactlyOneThatSaveWrites() {
        listOf("ticket.jpg", "a b", "🚲".repeat(255), "...").forEach { assertTrue(it, DriveNames.allows(it)) }
        listOf("", " a", "a ", "a\nb", "a/b", ".", "..", "a".repeat(256), "a\u0000").forEach { assertFalse(it, DriveNames.allows(it)) }
    }

    @Test
    fun thePickersNameBecomesOneThatCanBeStored() {
        fun nameOf(said: String?) = DriveNames.ofPicked(said, otherwise = "File").also { assertTrue(it, DriveNames.allows(it)) }
        assertEquals("ticket.jpg", nameOf("ticket.jpg"))
        assertEquals(".._a_b c.pdf", nameOf(" ../a/b\nc.pdf "))
        listOf(null, "", "  ", ".", " .. ", "\n").forEach { assertEquals("File", nameOf(it)) }
        assertEquals("_", nameOf("/"))
        assertEquals("🚲".repeat(255), nameOf("🚲".repeat(300)))
        // Cut first, and the space that is then at the end goes.
        assertEquals("a".repeat(254), nameOf("a".repeat(254) + " b.pdf"))
    }

    @Test
    fun twoNamesAreTheSameWithoutTheirCapitals() {
        assertEquals(DriveNames.keyOf("TRIP Ä.PDF"), DriveNames.keyOf("trip ä.pdf"))
        assertFalse(DriveNames.keyOf("e") == DriveNames.keyOf("é"))
    }

    @Test
    fun aTakenNameGetsTheFirstFreeNumber() {
        fun free(name: String, vararg taken: String, isFile: Boolean = true) = DriveNames.free(name, isFile, taken.map(DriveNames::keyOf).toSet())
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
        assertEquals("🚲".repeat(247) + " (2).pdf", DriveNames.free(long, isFile = true, setOf(DriveNames.keyOf(long))))
        val allEnding = "a." + "b".repeat(253)
        val numbered = DriveNames.free(allEnding, isFile = true, setOf(allEnding))
        assertEquals("a." + "b".repeat(249) + " (2)", numbered)
        assertTrue(DriveNames.allows(numbered))
        // The cut can leave a space at the end, which the number keeps inside.
        val spaces = "a".repeat(250) + " bcde"
        assertTrue(DriveNames.allows(DriveNames.free(spaces, isFile = false, setOf(spaces))))
    }

    @Test
    fun theTypeComesFromThePickerAndElseFromTheEnding() {
        val known = mapOf("pdf" to "application/pdf", "odd" to "not a type")
        fun typeOf(said: String?, name: String) = DriveTypes.ofPicked(said, name, known::get).also { assertTrue(it, DriveTypes.allows(it)) }
        assertEquals("image/jpeg", typeOf("Image/JPEG", "ticket.pdf"))
        listOf(null, "", "application/octet-stream", "pdf", "a/b/c", "image/*", "text/plain; charset=utf-8", "a/" + "b".repeat(126)).forEach {
            assertEquals("$it", "application/pdf", typeOf(it, "ticket.PDF"))
        }
        listOf("ticket", "ticket.", ".pdf", "ticket.none", "ticket.odd").forEach { assertEquals(it, DriveTypes.ANY, typeOf(null, it)) }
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
