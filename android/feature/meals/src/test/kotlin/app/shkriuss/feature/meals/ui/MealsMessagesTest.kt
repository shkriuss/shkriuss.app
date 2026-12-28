package app.shkriuss.feature.meals.ui

import android.app.Application
import android.content.ComponentName
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.photos.PhotoProblem
import app.shkriuss.core.photos.files.CopyResult
import app.shkriuss.core.photos.files.FileState
import app.shkriuss.feature.meals.MealsMessage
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
 * docs/apps/meals/spec.md writes them ("Screens", "Photos" and "A write
 * fails"). Each problem has its own words: a mix-up would send the user
 * to the wrong place.
 */
@RunWith(RobolectricTestRunner::class)
class MealsMessagesTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(PlainActivity).around(compose)

    private val format = MealsFormat(ApplicationProvider.getApplicationContext<Application>().resources, Locale.UK)

    /** What [words] gives for each of [values], as a screen would draw them. */
    private fun <T> drawn(values: Iterable<T>, words: @Composable (T) -> String?): Map<T, String?> {
        val given = LinkedHashMap<T, String?>()
        compose.setContent { values.forEach { given[it] = words(it) } }
        compose.waitForIdle()
        return given
    }

    @Test
    fun eachReasonAPhotoWasNotAddedHasItsWords() {
        val expected = mapOf(
            PhotoProblem.NoPlaceLeft(1) to "A meal holds at most 4 photos. 1 photo was not added.",
            PhotoProblem.NoPlaceLeft(2) to "A meal holds at most 4 photos. 2 photos were not added.",
            PhotoProblem.AllFull to "Meals keeps 2 GB of photos. Delete some to add more.",
            PhotoProblem.TooLarge to "This photo is too large.",
            PhotoProblem.CannotDecode to "Meals cannot read this photo.",
            PhotoProblem.CouldNotRead to "Could not read the photo. Pick it again.",
            PhotoProblem.CouldNotAdd to "Could not add the photo. The phone may be full.",
            PhotoProblem.CameraNotStarted to "Could not start the camera. The phone may be full.",
            PhotoProblem.NoCameraApp to "No camera app can take a photo. Choose a photo instead.",
            PhotoProblem.CameraGaveNoPhoto to "The camera gave no photo. Take it again.",
            PhotoProblem.KeysNotUsable to "Meals cannot open its photos now. Open Recovery key in Settings.",
        )

        assertEquals(expected, drawn(expected.keys) { mealsMessageText(MealsMessage.NotAdded(it), format) })
    }

    @Test
    fun theSnackbarsOfAMealHaveTheirWords() {
        val expected = mapOf(
            MealsMessage.MealAdded to "Meal added",
            MealsMessage.MealsFull to "Meals keeps 50,000 meals. Delete some to add more.",
            MealsMessage.CouldNotChange to "Could not change your meals. Try again.",
        )

        assertEquals(expected, drawn(expected.keys) { mealsMessageText(it, format) })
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
        assertEquals(expected, drawn(expected.keys) { mealsMessageText(MealsMessage.Copy(it), format) })
    }

    @Test
    fun aPhotoThatCannotBeOpenedSaysWhyAndOneThatCanSaysNothing() {
        val expected = mapOf(
            null to null,
            FileState.READY to null,
            FileState.NOT_ON_PHONE to "Not on this phone",
            FileState.KEYS_NOT_USABLE to "Meals cannot open its photos now. Open Recovery key in Settings.",
            FileState.NO_LONGER_OPENS to "This photo can no longer be opened",
            FileState.DAMAGED to "This photo is damaged",
        )

        assertEquals("Every state has its words", FileState.entries.toSet(), expected.keys.filterNotNull().toSet())
        assertEquals(expected, drawn(expected.keys) { photoStateText(it) })
    }

    /** Lets Robolectric start a plain [ComponentActivity], which no manifest of this module declares. */
    private object PlainActivity : ExternalResource() {
        override fun before() {
            val app = RuntimeEnvironment.getApplication()
            shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        }
    }
}
