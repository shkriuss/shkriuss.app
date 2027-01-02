package app.shkriuss.feature.photos

import app.shkriuss.core.photos.PictureTries
import app.shkriuss.core.photos.PicturesInTurn
import app.shkriuss.core.photos.Thumbnails
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.core.testing.jpeg
import app.shkriuss.core.testing.testPreferences
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** What a square shows of its photo (docs/apps/photos/spec.md, "Photos, the timeline", point 4, and "Photos that cannot be opened"). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SquareLooksTest {
    private val photos = TestPhotos()
    private val streams = RealStreams(photos)
    private val screen = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val looks = SquareLooks(
        streams.reader,
        Thumbnails(
            streams.reader,
            photos.store,
            streams.keys.crypto.files,
            streams.isUsable,
            PhotosLimits.THUMBNAIL,
            PicturesInTurn(PictureTries(testPreferences())),
            Dispatchers.IO,
        ),
    )

    @After
    fun close() {
        screen.end()
        photos.close()
    }

    private val picture = jpeg(640, 480)

    /** The square of the photo [id], which shows until the test ends. */
    private fun squareOf(id: String, size: Int = picture.size): StateFlow<SquareLook> =
        looks.of(id, size.toLong(), "image/jpeg").stateIn(screen, SharingStarted.Eagerly, SquareLook())

    private fun StateFlow<SquareLook>.awaitNoImage(): FileState? = await { it.hasNoImage }.also { assertNull(it.image) }.state

    @Test
    fun aPhotoShowsTheMiddleOfItsPicture() {
        val shown = squareOf(streams.photo(picture)).await { it.image != null }
        assertEquals(360 to 360, shown.image?.let { it.width to it.height })
        assertEquals(SquareLook(shown.image, FileState.READY, hasNoImage = false), shown)
    }

    @Test
    fun aPhotoThatAndroidCannotReadHasNoPictureAndCanStillBeOpened() {
        val noPicture = ByteArray(500) { 7 }
        assertEquals(FileState.READY, squareOf(streams.photo(noPicture), noPicture.size).awaitNoImage())
    }

    @Test
    fun aPhotoWhoseStreamIsGoneIsNotOnThisPhoneUntilItComesBack() {
        val id = streams.photo(picture)
        val stream = photos.store.stream(id)
        val away = File(context.cacheDir, "away")
        assertTrue(stream.renameTo(away))
        val square = squareOf(id)
        assertEquals(FileState.NOT_ON_PHONE, square.awaitNoImage())
        assertTrue(away.renameTo(stream))
        stays { square.value.hasNoImage }
        looks.lookAgain()
        assertEquals(FileState.READY, square.await { it.image != null }.state)
    }

    /** Its stream has the right length, so only the read for the thumbnail finds the damage. */
    @Test
    fun damageThatTheThumbnailMeetsIsSaid() {
        val id = streams.photo(picture)
        streams.damage(id)
        assertEquals(FileState.DAMAGED, squareOf(id).awaitNoImage())
    }

    @Test
    fun whileTheKeysMayNotBeUsedNothingIsSaidOfIt() {
        val id = streams.photo(picture)
        streams.isUsable.value = false
        val square = squareOf(id)
        stays { square.value == SquareLook() }
        streams.isUsable.value = true
        square.await { it.image != null }
    }

    /** A picture that shows does not go and come back each time Photos comes to the screen. */
    @Test
    fun aPictureThatShowsStays() {
        val id = streams.photo(picture)
        val square = squareOf(id)
        val image = square.await { it.image != null }.image
        assertTrue(photos.store.stream(id).delete())
        looks.lookAgain()
        assertSame(image, square.await { it.state == FileState.NOT_ON_PHONE }.image)
    }

    @Test
    fun whileTheDatabaseCannotBeReadTheSquareSaysNothingWrong() {
        val id = streams.photo(picture)
        photos.database.sql("ALTER TABLE photo RENAME TO photo_away")
        val square = squareOf(id)
        assertNull(square.awaitNoImage())
        photos.database.sql("ALTER TABLE photo_away RENAME TO photo")
        looks.lookAgain()
        square.await { it.image != null }
    }
}
