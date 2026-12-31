package app.shkriuss.feature.shelf.ui

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.feature.shelf.ShelfMessage
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/**
 * The words of each snackbar, and of a photo that cannot be opened, as
 * docs/apps/shelf/spec.md writes them ("Screens", "Photos" and "A write
 * fails"). Each problem has its own words: a mix-up would send the user
 * to the wrong place.
 */
@RunWith(RobolectricTestRunner::class)
class ShelfMessagesTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(PlainActivity).around(compose)

    private val format = ShelfFormat(ApplicationProvider.getApplicationContext<Application>().resources, Locale.UK)

    /** What [words] gives, as a screen would draw it. */
    private fun <T : Any> drawn(words: @Composable () -> T): T {
        lateinit var given: T
        compose.setContent { given = words() }
        compose.waitForIdle()
        return given
    }

    /** The words of the snackbar for each of [messages]. */
    private fun words(messages: Iterable<ShelfMessage>): Map<ShelfMessage, String> = drawn { messages.associateWith { messageText(it, format) } }

    @Test
    fun eachReasonAPhotoWasNotAddedHasItsWords() {
        val expected = mapOf<ShelfMessage, String>(
            ShelfMessage.PhotoNotAdded(PhotoProblem.NoPlaceLeft(1)) to "An item holds at most 4 photos. 1 photo was not added.",
            ShelfMessage.PhotoNotAdded(PhotoProblem.NoPlaceLeft(2)) to "An item holds at most 4 photos. 2 photos were not added.",
            ShelfMessage.PhotoNotAdded(PhotoProblem.AllFull) to "Shelf keeps 2 GB of photos. Delete some to add more.",
            ShelfMessage.PhotoNotAdded(PhotoProblem.TooLarge) to "This photo is too large.",
            ShelfMessage.PhotoNotAdded(PhotoProblem.CannotDecode) to "Shelf cannot read this photo.",
            ShelfMessage.PhotoNotAdded(PhotoProblem.CouldNotRead) to "Could not read the photo. Pick it again.",
            ShelfMessage.PhotoNotAdded(PhotoProblem.CouldNotAdd) to "Could not add the photo. The phone may be full.",
            ShelfMessage.PhotoNotAdded(PhotoProblem.CameraNotStarted) to "Could not start the camera. The phone may be full.",
            ShelfMessage.PhotoNotAdded(PhotoProblem.NoCameraApp) to "No camera app can take a photo. Choose a photo instead.",
            ShelfMessage.PhotoNotAdded(PhotoProblem.CameraGaveNoPhoto) to "The camera gave no photo. Take it again.",
            ShelfMessage.PhotoNotAdded(PhotoProblem.KeysNotUsable) to "Shelf cannot open its photos now. Open Recovery key in Settings.",
        )

        assertEquals(expected, words(expected.keys))
    }

    @Test
    fun theSnackbarsOfAnItemHaveTheirWords() {
        val expected = mapOf<ShelfMessage, String>(
            ShelfMessage.ItemAdded to "Item added",
            ShelfMessage.TooManyItems to "Shelf keeps 10,000 items. Delete some to add more.",
            ShelfMessage.NotChanged to "Could not change your items. Try again.",
        )

        assertEquals(expected, words(expected.keys))
    }

    @Test
    fun eachEndOfSaveACopySaysWhatIsInThePlaceTheUserChose() {
        val expected = mapOf(
            CopyResult.SAVED to "Copy saved",
            CopyResult.DAMAGED to "This photo is damaged. No copy was saved.",
            CopyResult.DAMAGED_PART_LEFT to "This photo is damaged. Part of it may be in the place you chose. Delete it there.",
            CopyResult.FAILED to "Could not save the copy.",
            CopyResult.BUSY to "Could not save the copy.",
            CopyResult.FAILED_PART_LEFT to "Could not save the copy. Part of it may be in the place you chose. Delete it there.",
        )

        assertEquals("Every result has its words", CopyResult.entries.toSet(), expected.keys)
        assertEquals(expected.mapKeys { ShelfMessage.Copied(it.key) }, words(expected.keys.map(ShelfMessage::Copied)))
    }

    @Test
    fun aPhotoThatCannotBeOpenedSaysWhyInTheFormAndInThePhotoView() {
        val expected = mapOf(
            FileState.NOT_ON_PHONE to "Not on this phone",
            FileState.KEYS_NOT_USABLE to "Shelf cannot open its photos now. Open Recovery key in Settings.",
            FileState.NO_LONGER_OPENS to "This photo can no longer be opened",
            FileState.DAMAGED to "This photo is damaged",
        )

        assertEquals("Every state but one has its words", FileState.entries.toSet() - FileState.READY, expected.keys)
        assertEquals(listOf(expected, expected), drawn { listOf(photosSectionWords(format).cannotOpen, photoViewWords("Photo 1 of 1").cannotOpen) })
    }

    /** Lets Robolectric start a plain [ComponentActivity], which no manifest of this module declares. */
    private object PlainActivity : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
}
