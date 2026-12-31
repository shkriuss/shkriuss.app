package app.shkriuss.feature.repairs.ui

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.feature.repairs.RepairsMessage
import app.shkriuss.feature.repairs.Undo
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
 * docs/apps/repairs/spec.md writes them ("Screens", "Photos" and "A write
 * fails"). Each problem has its own words: a mix-up would send the user to
 * the wrong place.
 */
@RunWith(RobolectricTestRunner::class)
class RepairsMessagesTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(PlainActivity).around(compose)

    private val format = RepairsFormat(ApplicationProvider.getApplicationContext<Application>().resources, Locale.UK, is24Hour = true)

    /** What [words] gives for each of [values], as a screen would draw them. */
    private fun <T, W> drawn(values: Iterable<T>, words: @Composable (T) -> W): Map<T, W> {
        val given = LinkedHashMap<T, W>()
        compose.setContent { values.forEach { given[it] = words(it) } }
        compose.waitForIdle()
        return given
    }

    @Test
    fun eachReasonAPhotoWasNotAddedHasItsWords() {
        val expected = mapOf(
            PhotoProblem.NoPlaceLeft(1) to "An entry holds at most 8 photos. 1 photo was not added.",
            PhotoProblem.NoPlaceLeft(2) to "An entry holds at most 8 photos. 2 photos were not added.",
            PhotoProblem.AllFull to "Repairs keeps 2 GB of photos. Delete some to add more.",
            PhotoProblem.TooLarge to "This photo is too large.",
            PhotoProblem.CannotDecode to "Repairs cannot read this photo.",
            PhotoProblem.CouldNotRead to "Could not read the photo. Pick it again.",
            PhotoProblem.CouldNotAdd to "Could not add the photo. The phone may be full.",
            PhotoProblem.CameraNotStarted to "Could not start the camera. The phone may be full.",
            PhotoProblem.NoCameraApp to "No camera app can take a photo. Choose a photo instead.",
            PhotoProblem.CameraGaveNoPhoto to "The camera gave no photo. Take it again.",
            PhotoProblem.KeysNotUsable to "Repairs cannot open its photos now. Open Recovery key in Settings.",
        )
        assertEquals(expected, drawn(expected.keys) { repairsMessageText(RepairsMessage.PhotoNotAdded(it), format) })
    }

    @Test
    fun theSnackbarsOfAnEntryAndAThingHaveTheirWords() {
        val ofThing = Undo(Undo.Step("thing", 1), emptyList())
        val ofEntry = Undo(null, emptyList())
        val expected = mapOf(
            RepairsMessage.EntryAdded to "Entry added",
            RepairsMessage.TooManyEntries to "Repairs keeps 20,000 entries. Delete some to add more.",
            RepairsMessage.Deleted(ofEntry) to "Entry deleted",
            RepairsMessage.Deleted(ofThing) to "Thing deleted",
            RepairsMessage.UndoRefused(ofThing) to "Could not change your repairs. Try again.",
            RepairsMessage.NotChanged to "Could not change your repairs. Try again.",
        )
        assertEquals(expected, drawn(expected.keys) { repairsMessageText(it, format) })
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
        assertEquals(expected, drawn(expected.keys) { repairsMessageText(RepairsMessage.Copied(it), format) })
    }

    @Test
    fun aPhotoThatCannotBeOpenedSaysWhyInTheFormAndInThePhotoView() {
        val expected = mapOf(
            FileState.NOT_ON_PHONE to "Not on this phone",
            FileState.KEYS_NOT_USABLE to "Repairs cannot open its photos now. Open Recovery key in Settings.",
            FileState.NO_LONGER_OPENS to "This photo can no longer be opened",
            FileState.DAMAGED to "This photo is damaged",
        )
        val words = drawn(listOf("form", "view")) { if (it == "form") photosSectionWords(format).cannotOpen else photoViewWords("Photo 1 of 2").cannotOpen }
        assertEquals(mapOf("form" to expected, "view" to expected), words)
    }

    /** Lets Robolectric start a plain [ComponentActivity], which no manifest of this module declares. */
    private object PlainActivity : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
}
