package app.shkriuss.core.photos

import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.crypto.fixtures.SoftwareKeysApp
import app.shkriuss.core.photos.files.StreamReader
import app.shkriuss.core.photos.files.StreamStore
import app.shkriuss.core.photos.files.TestRecords
import app.shkriuss.core.photos.fixtures.TestSource
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * What an app sets for its photos, and what this module sets for every
 * app. The tests of Meals show the rest of it with its database
 * (`PhotoFilesTest`).
 */
@RunWith(RobolectricTestRunner::class)
class PhotoAddsTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val folder by lazy { temporary.newFolder() }
    private val crypto by lazy { SoftwareKeysApp(File(folder, "shk-keys"), AppName.of("test")).crypto }
    private val records by lazy { TestRecords(StreamStore(File(folder, "photos"))) }

    private val adds by lazy {
        PhotoAdds(records, crypto.files, MutableStateFlow(true), Mutex(), Dispatchers.IO, mostBytes = 1_000) { Made.Photo(JPEG) }
    }

    private fun add(used: Long): PhotoAdded = runBlocking { adds.make(TestSource(ByteArray(1))) { used } }

    @Test
    fun aPhotoIsAddedUpToTheMostBytesThatTheAppKeepsAndNotPastThem() {
        val fits = add(used = 900) as PhotoAdded.Kept
        assertEquals(100L, fits.photo.size)
        val stored = runBlocking { StreamReader(records, crypto, MutableStateFlow(true), Dispatchers.IO).open(fits.photo.id).use { it.readBytes() } }
        assertArrayEquals(JPEG, stored)
        records.save(fits.photo)

        assertEquals(PhotoProblem.AllFull, (add(used = 901) as PhotoAdded.Refused).problem)
        assertEquals(PhotoProblem.AllFull, (add(used = 1_000) as PhotoAdded.Refused).problem)
        assertFalse(records.hasNewFiles())
    }

    /** Every app keeps its photos so: a change of one of these changes what Meals stores (docs/apps/meals/spec.md, "Making the stored photo"). */
    @Test
    fun theStoredPhotoHasTheLimitsOfTheSpecification() {
        assertEquals(200_000_000L, StoredPhoto.MOST_PIXELS)
        assertEquals(2_048, StoredPhoto.LONGER_SIDE)
        assertEquals(85, StoredPhoto.JPEG_QUALITY)
        assertEquals(10_000_000L, StoredPhoto.MOST_BYTES)
    }

    private companion object {
        val JPEG = ByteArray(100) { it.toByte() }
    }
}
