package app.shkriuss.feature.photos

import app.shkriuss.core.data.RecordFields
import app.shkriuss.core.data.RecordTimes
import app.shkriuss.feature.photos.data.AlbumEntity
import app.shkriuss.feature.photos.data.AlbumPhotoEntity
import app.shkriuss.feature.photos.data.PhotoEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The limits of every stored value and the wiped form (docs/apps/photos/spec.md, "Data" and "Limits, defaults and units"). */
class PhotosRulesTest {
    private val fields = RecordFields(idOf(1), createdAt = 1, updatedAt = 2, deletedAt = null)
    private val deleted = fields.copy(deletedAt = 2)
    private val photo = PhotoEntity(fields, 1, "a.jpg", "image/jpeg", 5, 7, 0, null, WRAPPED_KEY)
    private val album = AlbumEntity(fields, 1, "Trips")
    private val entry = AlbumPhotoEntity(fields, 1, idOf(2), idOf(3))

    @Test
    fun theLimitsAreThoseOfTheSpecification() {
        assertEquals(4_000_000_000, PhotosLimits.MOST_BYTES)
        assertEquals(500_000_000, PhotosLimits.KEEP_FREE_BYTES)
        assertEquals(listOf(100_000, 1_000, 1_000, 100), listOf(PhotosLimits.MOST_PHOTOS, PhotosLimits.MOST_ALBUMS, PhotosLimits.MOST_OF_A_PICK, AlbumNames.MOST))
        assertEquals(100_000_000, PhotosLimits.MOST_BYTES_OF_A_PICTURE_READ)
    }

    @Test
    fun aPhotoOutsideItsLimitsIsNotAllowed() {
        listOf(
            photo,
            photo.copy(mimeType = "video/mp4", size = 4_000_000_000, takenAt = ClockTime.FIRST, takenFrom = 3, trashedAt = RecordTimes.LAST_MILLIS),
            photo.copy(size = 1, takenAt = ClockTime.LAST, trashedAt = 0, wrappedKey = WRAPPED_KEY.copyOf(50)),
            photo.copy(name = "a".repeat(255), wrappedKey = WRAPPED_KEY.copyOf(1_024)),
        ).forEach { assertTrue("$it", PhotosRules.isAllowed(it)) }
        listOf(
            photo.copy(name = ""),
            photo.copy(name = " a"),
            photo.copy(name = "a/b"),
            photo.copy(mimeType = "image/JPEG"),
            photo.copy(mimeType = "image/"),
            photo.copy(mimeType = "application/pdf"),
            photo.copy(mimeType = "imagelike/png"),
            photo.copy(size = 0),
            photo.copy(size = 4_000_000_001),
            photo.copy(takenAt = ClockTime.FIRST - 1),
            photo.copy(takenAt = ClockTime.LAST + 1),
            photo.copy(takenFrom = -1),
            photo.copy(takenFrom = 4),
            photo.copy(trashedAt = -1),
            photo.copy(trashedAt = RecordTimes.LAST_MILLIS + 1),
            photo.copy(wrappedKey = WRAPPED_KEY.copyOf(49)),
            photo.copy(wrappedKey = WRAPPED_KEY.copyOf(1_025)),
            photo.copy(wrappedKey = WRAPPED_KEY.reversedArray()),
        ).forEach { assertFalse("$it", PhotosRules.isAllowed(it)) }
    }

    @Test
    fun anEntryNamesTwoRecords() {
        assertTrue(PhotosRules.isAllowed(entry))
        listOf(entry.copy(albumId = ""), entry.copy(photoId = ""), entry.copy(albumId = "none"), entry.copy(photoId = idOf(3).replace("-4111-", "-1111-")))
            .forEach { assertFalse("$it", PhotosRules.isAllowed(it)) }
    }

    @Test
    fun aNameOfAnAlbumHas1To100CharactersOnOneLine() {
        mapOf(
            "Trips" to null,
            "🚲".repeat(100) to null,
            "  ${"a".repeat(100)}\n" to null,
            "a/b" to null,
            "" to AlbumNameProblem.EMPTY,
            " \n\u00A0" to AlbumNameProblem.EMPTY,
            "a".repeat(101) to AlbumNameProblem.TOO_LONG,
        ).forEach { (typed, problem) -> assertEquals(typed, problem, AlbumNames.problemOf(typed)) }
        assertNull(AlbumNames.problemOf("Trips"))
        assertTrue(PhotosRules.isAllowed(album))
        listOf("", " Trips", "Trips ", "a\nb", "a\u0000b", "a".repeat(101)).forEach { assertFalse(it, PhotosRules.isAllowed(album.copy(name = it))) }
    }

    @Test
    fun onlyADeletedRecordIsInTheWipedForm() {
        val wipedPhoto = PhotosRules.wiped(photo.copy(trashedAt = 1, takenFrom = 3))
        assertEquals(PhotoEntity(fields, 1, "", "", 0, 0, 0, null, ByteArray(0)), wipedPhoto)
        assertEquals(AlbumEntity(fields, 1, ""), PhotosRules.wiped(album))
        assertEquals(AlbumPhotoEntity(fields, 1, "", ""), PhotosRules.wiped(entry))

        assertTrue(PhotosRules.mayBeTaken(photo) && PhotosRules.mayBeTaken(album) && PhotosRules.mayBeTaken(entry))
        assertTrue(PhotosRules.mayBeTaken(wipedPhoto.copy(record = deleted)))
        assertTrue(PhotosRules.mayBeTaken(PhotosRules.wiped(album).copy(record = deleted)))
        assertTrue(PhotosRules.mayBeTaken(PhotosRules.wiped(entry).copy(record = deleted)))

        assertFalse("Not deleted", PhotosRules.mayBeTaken(wipedPhoto) || PhotosRules.mayBeTaken(PhotosRules.wiped(album)) || PhotosRules.mayBeTaken(PhotosRules.wiped(entry)))
        assertFalse("Not wiped", PhotosRules.mayBeTaken(photo.copy(record = deleted)) || PhotosRules.mayBeTaken(album.copy(record = deleted)))
        assertFalse("One value that was not wiped", PhotosRules.mayBeTaken(wipedPhoto.copy(record = deleted, takenAt = 7)))
        assertFalse("One value that was not wiped", PhotosRules.mayBeTaken(PhotosRules.wiped(entry).copy(record = deleted, photoId = idOf(3))))
    }
}
