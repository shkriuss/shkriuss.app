package app.shkriuss.meals

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.security.SecurityActivity
import app.shkriuss.core.sync.R as SyncR
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.sync.SyncAppState
import app.shkriuss.core.sync.SyncStop
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.meals.MealChanges
import app.shkriuss.feature.meals.MealKind
import app.shkriuss.feature.meals.R
import app.shkriuss.feature.meals.data.MealEntity
import app.shkriuss.feature.meals.ui.MealsFormat
import java.io.FileNotFoundException
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowActivity

/**
 * What Meals' screens do and what TalkBack hears
 * (docs/apps/meals/spec.md, "Screens", "Photos" and "TalkBack"), with the
 * real activity and the app lock off, on Wednesday 16 December 2026 at
 * 13:05. The rules behind the screens have their own tests in
 * feature/meals; these check what the user sees and does, and what Meals
 * starts of Android's camera, photo picker and "create document".
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedMealsApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MealsScreensTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<MealsActivity>

    @Before
    fun theSpecsClockAndAPicker() {
        use24HourClock()
        pickerDocuments()
    }

    @After
    fun closeTheScreen() {
        if (::scenario.isInitialized) scenario.close()
    }

    /** Starts Meals on Today, and waits until it shows [ready]. With [extras], another app starts it, and sends them along. */
    private fun start(ready: String = words(R.string.meals_no_meals_today), extras: Bundle = Bundle()) {
        scenario = ActivityScenario.launch(Intent(ApplicationProvider.getApplicationContext(), MealsActivity::class.java).putExtras(extras))
        compose.waitForText(ready)
    }

    // Today.

    @Test
    fun mealsStartsOnTodayAndAnEmptyDaySaysSo() {
        start()

        compose.onNode(hasText(words(R.string.meals_today)) and isHeading()).assertExists()
        val add = words(R.string.meals_add_meal)
        compose.onNode((hasText(add) or hasContentDescription(add)) and hasClickAction()).assertExists()
    }

    @Test
    fun aNewMealStartsTodayAtTheCurrentMinuteWithTheKindOfThatTimeAndSaveAddsIt() {
        start()
        compose.tap(R.string.meals_add_meal)

        compose.waitForText(words(R.string.meals_new_meal))
        compose.onNode(hasText(words(R.string.meals_lunch)) and isSelected()).assertExists()
        compose.onNode(readsAs("${words(R.string.meals_time)}, 13:05")).assertExists()
        compose.onNode(hasText(words(R.string.meals_photos)) and isHeading()).assertExists()
        assertNoText(words(R.string.meals_delete))
        compose.onNode(field(words(R.string.meals_what_you_ate))).performTextInput("Khachapuri")
        compose.tap(R.string.meals_save)

        compose.waitForText(words(R.string.meals_meal_added))
        compose.waitFor(readsAs("Khachapuri, lunch at 13:05"))
        assertNoText(words(R.string.meals_new_meal))
    }

    @Test
    fun aMealRowReadsAsOneItemWithTheActionEditAndOpensTheFormOnTheMeal() {
        seed { newMeal("Khachapuri", photos = listOf(newPhoto(), newPhoto())) }
        start(ready = "Khachapuri")

        val row = readsAs("Khachapuri, lunch at 13:05, 2 photos")
        compose.waitFor(row)
        compose.onNode(row).assert(hasEditAction)
        compose.waitForText("Lunch · 13:05 · 2 photos")
        compose.tap(row)

        compose.waitForText(words(R.string.meals_edit_meal))
        compose.onNode(field(words(R.string.meals_what_you_ate))).performTextReplacement("Lobio")
        compose.tap(R.string.meals_save)
        compose.waitFor(readsAs("Lobio, lunch at 13:05, 2 photos"))
    }

    @Test
    fun deleteClosesTheFormWithASnackbarWhoseUndoBringsTheMealBack() {
        seed { newMeal("Khachapuri") }
        start(ready = "Khachapuri")
        compose.tap(rowMatcher("Khachapuri, "))
        compose.tap(R.string.meals_delete)

        compose.waitForText(words(R.string.meals_meal_deleted))
        compose.waitForText(words(R.string.meals_no_meals_today))
        compose.tap(DesignR.string.shk_undo)

        compose.waitFor(readsAs("Khachapuri, lunch at 13:05"))
    }

    @Test
    fun goingToHistoryEndsTheUndoAndTheDeletedMealIsWiped() {
        val meal = seed { newMeal("Khachapuri", note = "With an egg") }
        start(ready = "Khachapuri")
        compose.tap(rowMatcher("Khachapuri, "))
        compose.tap(R.string.meals_delete)
        compose.waitForText(words(R.string.meals_meal_deleted))

        compose.tap(hasText(words(R.string.meals_history)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and !isHeading())

        compose.waitForGone(hasText(words(R.string.meals_meal_deleted)))
        // The wiped form keeps no name and no note.
        compose.waitUntil(5_000) { runBlocking { testApp.test.database.meals().find(meal) }?.let { it.name.isEmpty() && it.note.isEmpty() } == true }
    }

    @Test
    fun closingAChangedFormAsksFirstAndKeepEditingBringsItBack() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.waitFor(field(words(R.string.meals_what_you_ate)))
        compose.onNode(field(words(R.string.meals_what_you_ate))).performTextInput("Khachapuri")

        swipeTheSheetDown()

        compose.waitForText(words(R.string.meals_discard_question))
        compose.tap(R.string.meals_keep_editing)
        compose.waitFor(field(words(R.string.meals_what_you_ate)) and hasText("Khachapuri", substring = true))
        swipeTheSheetDown()
        compose.tap(R.string.meals_discard)

        compose.waitForGone(hasText(words(R.string.meals_new_meal)))
        compose.waitForText(words(R.string.meals_no_meals_today))
        assertEquals(0, runBlocking { testApp.test.services.repository.shownMealCount() })
    }

    @Test
    fun closingAFormWithNoChangeClosesItAtOnce() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.waitForText(words(R.string.meals_new_meal))

        swipeTheSheetDown()

        compose.waitForGone(hasText(words(R.string.meals_new_meal)))
        assertNoText(words(R.string.meals_discard_question))
    }

    @Test
    fun theTimePickerRefusesATimeThatHasNotComeYet() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.tap(rowMatcher("${words(R.string.meals_time)}, "))
        compose.onNode(field(words(DesignR.string.shk_hour))).performTextReplacement("23")
        compose.tap(DesignR.string.shk_ok)

        compose.waitForText(words(R.string.meals_time_later))
        // The time picker's own Cancel, not the form's.
        compose.tap(hasText(words(DesignR.string.shk_cancel)) and hasAnyAncestor(hasAnyDescendant(field(words(DesignR.string.shk_hour)))))
        compose.onNode(readsAs("${words(R.string.meals_time)}, 13:05")).assertExists()
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysARefusedSaveScrollsToTheNameAndItsWords() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.waitForText(words(R.string.meals_new_meal))
        saveATooLongNameTwice()
    }

    @Test
    fun underALongNoteARefusedSaveScrollsToTheNameAndItsWords() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.waitForText(words(R.string.meals_new_meal))
        compose.onNode(field(words(R.string.meals_note))).performTextReplacement("Egg\n".repeat(40) + "Tea")
        saveATooLongNameTwice()
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysARefusedSaveScrollsToTheTimeAndItsWords() {
        compose.openAMealWithATimeThatHasNotComeYet(photos = listOf(newPhoto()), ::start)
        val time = readsAs("${words(R.string.meals_time)}, 20:00")
        repeat(2) {
            scrollToSave()
            compose.onNode(time).assertIsNotDisplayed()
            compose.tap(R.string.meals_save)

            compose.waitForText(words(R.string.meals_time_later))
            assertShowsWhole(time)
            assertShowsWhole(hasText(words(R.string.meals_time_later)))
        }
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysAFormThatOpensAgainShowsThatItsSaveWasRefused() {
        start()
        openANewMeal()
        aSaveRefusedAfterTheSwipeSaysSoInSight()
    }

    @Test
    fun underALongNoteAFormThatOpensAgainShowsThatItsSaveWasRefused() {
        start()
        openANewMeal()
        compose.onNode(field(words(R.string.meals_note))).performTextReplacement("Egg\n".repeat(40) + "Tea")
        aSaveRefusedAfterTheSwipeSaysSoInSight()
    }

    /** A sheet covers the bottom of the screen under it, where the snackbar was. */
    @Test
    fun aFormThatOpensWhileUndoShowsHasItUnderItsButtons() {
        deleteAMeal()
        openANewMeal()
        compose.onNode(field(words(R.string.meals_what_you_ate))).performTextInput("Soup")

        compose.waitFor(undoOnTheSheet)
        compose.onAllNodes(hasText(words(R.string.meals_meal_deleted))).assertCountEquals(1)
        scrollToSave()
        assertIsUnder(undoOnTheSheet, save)
        compose.tap(undoOnTheSheet)

        compose.waitForGone(undoOnTheSheet)
        compose.waitUntil(30_000) { runBlocking { testApp.test.services.repository.shownMealCount() } == 1 }
        // What was typed stays.
        compose.onNode(field(words(R.string.meals_what_you_ate)) and hasText("Soup", substring = true)).assertExists()
        closeTheForm()
        compose.waitFor(rowMatcher("Khachapuri, "))
    }

    /** The snackbar is on the screen while the form is away, and comes back with it. The room that the sheet makes for it hides neither the words nor Save. */
    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun whileUndoShowsAFormThatOpensAgainShowsThatItsSaveWasRefused() {
        deleteAMeal()
        openANewMeal()
        aSaveRefusedAfterTheSwipeSaysSoInSight()

        assertTheWordsAndSaveAreAboveUndo()
        // The same after Keep editing, at once too, when the sheet has not quite gone.
        for (atOnce in listOf(false, true)) {
            askAndKeepEditing(atOnce)
            assertTheWordsAndSaveAreAboveUndo()
        }
    }

    /** Leaves Today with no meal, and with the **Undo** of one. */
    private fun deleteAMeal() {
        seed { newMeal("Khachapuri") }
        start(ready = "Khachapuri")
        compose.tap(rowMatcher("Khachapuri, "))
        compose.tap(R.string.meals_delete)
        compose.waitForText(words(R.string.meals_meal_deleted))
    }

    /** The form has the snackbar. Its words of a refused save, **Save** and **Undo** all show, in this order. */
    private fun assertTheWordsAndSaveAreAboveUndo() {
        compose.waitFor(undoOnTheSheet)
        assertIsUnder(save, hasText(words(R.string.meals_not_saved)))
        assertIsUnder(undoOnTheSheet, save)
    }

    /** Swipes the open form away and presses **Keep editing**, [atOnce] in the frame in which the question shows. */
    private fun askAndKeepEditing(atOnce: Boolean) {
        val question = hasText(words(R.string.meals_discard_question))
        compose.mainClock.autoAdvance = !atOnce
        swipeTheSheetDown()
        if (atOnce) {
            compose.waitUntil(30_000) {
                compose.mainClock.advanceTimeByFrame()
                compose.onAllNodes(question).fetchSemanticsNodes().isNotEmpty()
            }
        }
        compose.tap(R.string.meals_keep_editing)
        compose.mainClock.autoAdvance = true
        compose.waitForGone(question)
        compose.waitFor(save)
        compose.waitForIdle()
    }

    /**
     * Swipes the form away while its Save waits for the database, which then
     * refuses it: the form opens again, and its words are in sight with Save
     * under them. Words at the edge of the window would be under a phone's
     * navigation bar, which Robolectric does not have.
     */
    private fun aSaveRefusedAfterTheSwipeSaysSoInSight() {
        refuseWritesTo(MealEntity.TABLE)
        testApp.test.databaseWork.close()
        scrollToSave()
        compose.tap(R.string.meals_save)
        swipeTheSheetDown()
        compose.waitForGone(field(words(R.string.meals_what_you_ate)))
        testApp.test.databaseWork.open()

        compose.waitForText(words(R.string.meals_not_saved))
        assertShowsWhole(hasText(words(R.string.meals_not_saved)))
        assertShowsWhole(save)
    }

    /** The words of the note stand next to Save: nothing has to scroll. */
    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysTheWordsOfATooLongNoteShowNextToSave() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.waitForText(words(R.string.meals_new_meal))
        compose.onNode(field(words(R.string.meals_note))).performTextReplacement("n".repeat(501))
        scrollToSave()
        compose.tap(R.string.meals_save)

        compose.waitFor(hasError("A note has at most 500 characters."))
        val note = compose.onNode(hasError("A note has at most 500 characters.")).assertIsDisplayed().fetchSemanticsNode()
        val bottom = note.positionInRoot.y + note.size.height
        assertEquals("The words under the note show", bottom, note.boundsInRoot.bottom, 1f)
    }

    /** The clock is far off: the form opens on the nearest day Meals keeps, its date picker works, and Today shows the saved meal. */
    @Test
    fun aMealIsSavedWithAClockFarOff() {
        start()
        val nearest = listOf(1960 to "Thu, Jan 1, 1970", 2101 to "Fri, Dec 16, 2101", 12_000 to "Fri, Dec 31, 9999")
        nearest.forEach { (year, day) ->
            testApp.test.clock.nowMillis = THE_TIME.withYear(year).toInstant(ZoneOffset.UTC).toEpochMilli()
            testApp.test.services.today.check()
            compose.tap(R.string.meals_add_meal)
            compose.waitForText(words(R.string.meals_new_meal))
            compose.onNode(field(words(R.string.meals_what_you_ate))).performTextInput("Lobio $year")
            compose.tap(rowMatcher("${words(R.string.meals_date)}, "))
            compose.tap(DesignR.string.shk_ok)
            compose.waitFor(readsAs("${words(R.string.meals_date)}, $day"))
            compose.tap(R.string.meals_save)
            compose.waitFor(rowMatcher("Lobio $year"))
        }
    }

    /** Today can move while the form is open: the date picker takes the day of the press, not the one Meals read up to a minute before. */
    @Test
    fun theDatePickerOffersTheDayItIsWhenItOpens() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.waitForText(words(R.string.meals_new_meal))
        theNextDayComes()

        compose.tap(rowMatcher("${words(R.string.meals_date)}, "))

        pickTheNextDay()
    }

    /** The user leaves Meals with the date picker open, and comes back on the next day. */
    @Test
    fun aDatePickerThatIsOpenWhenTheDayChangesOffersTheNewDay() {
        start()
        openTheDatePicker()
        scenario.moveToState(Lifecycle.State.CREATED)
        theNextDayComes()

        scenario.moveToState(Lifecycle.State.RESUMED)

        pickTheNextDay()
    }

    /** Android stops Meals while its date picker is open, and brings it back on the next day with its saved state alone. */
    @Test
    fun aDatePickerThatComesBackAfterAStopOffersTheNewDay() {
        val state = Bundle()
        Robolectric.buildActivity(MealsActivity::class.java).setup().use { first ->
            openTheDatePicker()
            compose.waitForTheWork()
            first.saveInstanceState(state)
        }
        theNextDayComes()

        Robolectric.buildActivity(MealsActivity::class.java).setup(state).use { pickTheNextDay() }
    }

    /** Android keeps the open picker under the number of its form, so the form must come back with that number, and no other may get it. */
    @Test
    fun aPickerComesBackAfterAStopWithItsFormAndOverNoOther() {
        afterAStop(
            before = {
                // The second form: the number of the first is also that of the first after a start.
                openANewMeal()
                closeTheForm()
                openANewMeal()
                compose.onNode(field(words(R.string.meals_what_you_ate))).performTextInput("Khachapuri")
                compose.tap(rowMatcher("${words(R.string.meals_time)}, "))
                compose.onNode(hourOfThePicker).performTextReplacement("10")
            },
        ) {
            compose.waitFor(hourOfThePicker and hasText("10"))
            compose.tap(DesignR.string.shk_ok)
            compose.waitForGone(hourOfThePicker)
            compose.waitFor(readsAs("${words(R.string.meals_time)}, 10:05"))
            compose.onNode(field(words(R.string.meals_what_you_ate))).assert(hasText("Khachapuri"))
            closeTheForm()
            openANewMeal()
            compose.waitForTheWork()
            compose.onNode(hourOfThePicker).assertDoesNotExist()
        }
    }

    // History and a day.

    @Test
    fun historyHasADayPerRowAndOpensItInPlaceWithBack() {
        seed {
            newMeal("Tea", MealKind.BREAKFAST, minute = 8 * 60)
            newMeal("Soup", day = TODAY.minusDays(1), photos = listOf(newPhoto()))
        }
        start(ready = "Tea")
        compose.tap(hasText(words(R.string.meals_history)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and !isHeading())

        compose.waitFor(readsAs("Today, 1 meal"))
        compose.tap(readsAs("Yesterday, 1 meal, 1 photo"))

        val title = format().fullDate(LocalDate.of(2026, 12, 15))
        compose.waitFor(hasText(title) and isHeading())
        compose.waitFor(readsAs("Soup, lunch at 13:05, 1 photo"))
        pressBack()
        compose.waitFor(readsAs("Today, 1 meal"))
        pressBack()
        compose.waitFor(hasText(words(R.string.meals_today)) and isHeading())
    }

    /** Android stops Meals in the background while a day of History is open, and brings it back later with its saved state alone. */
    @Test
    fun aDayOfHistoryComesBackAfterAStop() {
        seed { newMeal("Soup", day = TODAY.minusDays(1)) }

        afterAStop(before = { openYesterday() }) { compose.waitFor(yesterdayIsOpen) }
    }

    /** AndroidX kept the day as it was at the turn once nothing was open any more, and gave it back after the stop. */
    @Test
    fun aDayThatWasClosedAfterATurnOfThePhoneStaysClosedAfterAStop() {
        seed { newMeal("Soup", day = TODAY.minusDays(1)) }
        val closeAfterATurn = { first: ActivityController<MealsActivity> ->
            openYesterday()
            first.recreate()
            compose.waitFor(yesterdayIsOpen)
            first.get().onBackPressedDispatcher.onBackPressed()
            compose.waitFor(readsAs("Yesterday, 1 meal"))
        }

        afterAStop(closeAfterATurn) { compose.waitFor(readsAs("Yesterday, 1 meal")) }
    }

    // What another app sends along when it starts Meals.

    @Test
    fun valuesOfTheWrongKindFromAnotherAppDoNotCloseMeals() {
        seed { newMeal("Soup", day = TODAY.minusDays(1)) }
        val names = compose.whatAndroidKeepsOfAnOpenDayAndForm().keySet()

        start(extras = Bundle().apply { names.forEach { putBundle(it, Bundle()) } })
    }

    @Test
    fun valuesFromAnotherAppOpenNoFormAndNoDay() {
        seed { newMeal("Soup", day = TODAY.minusDays(1)) }
        val kept = compose.whatAndroidKeepsOfAnOpenDayAndForm()

        start(extras = kept)

        assertNoText(words(R.string.meals_new_meal))
        compose.tap(destination(words(R.string.meals_history)))
        compose.waitFor(readsAs("Yesterday, 1 meal"))
    }

    // Photos.

    @Test
    fun takeAPhotoStartsAndroidsCameraIntoTheCaptureFileAndItsPhotoJoinsTheForm() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.tap(R.string.meals_take_photo)

        val camera = compose.waitForOpened(scenario) { it.action == MediaStore.ACTION_IMAGE_CAPTURE }
        val capture = testApp.test.services.camera.captures.single().uri
        @Suppress("DEPRECATION")
        assertEquals(capture, camera.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT))
        assertTrue(camera.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
        // The camera app writes the photo through the camera provider, while Meals waits for it.
        resolver().openOutputStream(capture, "w")!!.use { it.write(plate(Color.RED)) }
        compose.theOpenedScreenCloses(scenario, answer = null, ok = true)

        compose.waitFor(readsAs(words(R.string.meals_photo_of, "1", "1")))
        assertThrows("The camera returned: the provider opens the file no more", FileNotFoundException::class.java) {
            resolver().openOutputStream(capture, "w")
        }
    }

    /** Another app can open a second screen of Meals over the first (docs/apps/meals/spec.md, "Taking a photo", point 1). */
    @Test
    fun twoScreensWithTwoOpenCamerasEachGetTheirOwnPhoto() {
        val photo = readsAs(words(R.string.meals_photo_of, "1", "1"))
        start()
        val first = scenario
        val cameraOfTheFirst = openACamera()
        first.moveToState(Lifecycle.State.CREATED)
        // The two scenarios tell their screens apart by the intent that started each.
        scenario = ActivityScenario.launch(Intent(ApplicationProvider.getApplicationContext(), MealsActivity::class.java).setIdentifier("second"))
        compose.waitForText(words(R.string.meals_no_meals_today))
        val cameraOfTheSecond = openACamera()

        cameraOfTheFirst.writesAPhoto()
        cameraOfTheSecond.writesAPhoto()
        cameraOfTheSecond.returnsTo(scenario)
        compose.waitFor(photo)
        scenario.close()
        scenario = first
        first.moveToState(Lifecycle.State.RESUMED)
        cameraOfTheFirst.returnsTo(first)

        compose.waitFor(photo)
        // The photo shows a moment before its capture file goes.
        compose.waitUntil("no capture file is left", GONE_MILLIS) { testApp.test.services.camera.folder.list().isNullOrEmpty() }
    }

    /** One of two open cameras. Robolectric keeps the starts of both screens in one queue, so each remembers its own. */
    private inner class OpenCamera(private val start: ShadowActivity.IntentForResult) {
        @Suppress("DEPRECATION")
        private val capture = checkNotNull(start.intent.getParcelableExtra<Uri>(MediaStore.EXTRA_OUTPUT))

        fun writesAPhoto() = resolver().openOutputStream(capture, "w")!!.use { it.write(plate(Color.RED)) }

        fun returnsTo(screen: ActivityScenario<MealsActivity>) = screen.onActivity {
            it.activityResultRegistry.dispatchResult(start.requestCode, Activity.RESULT_OK, null)
        }
    }

    /** Taps **Take a photo** in a new form of the screen in front. */
    private fun openACamera(): OpenCamera {
        compose.tap(R.string.meals_add_meal)
        compose.tap(R.string.meals_take_photo)
        compose.waitForOpened(scenario) { it.action == MediaStore.ACTION_IMAGE_CAPTURE }
        lateinit var camera: OpenCamera
        scenario.onActivity { camera = OpenCamera(shadowOf(it).nextStartedActivityForResult) }
        return camera
    }

    /** Android answers for a camera app that crashed as for one that was left: "cancelled". */
    @Test
    fun aCameraThatCrashedAfterItWroteThePhotoLosesNothingAndOneThatGaveNoPhotoSaysSo() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.tap(R.string.meals_take_photo)
        compose.waitForOpened(scenario) { it.action == MediaStore.ACTION_IMAGE_CAPTURE }
        val capture = testApp.test.services.camera.captures.single().uri
        resolver().openOutputStream(capture, "w")!!.use { it.write(plate(Color.RED)) }
        compose.theOpenedScreenCloses(scenario, answer = null, ok = false)

        compose.waitFor(readsAs(words(R.string.meals_photo_of, "1", "1")))
        compose.tap(R.string.meals_take_photo)
        compose.waitForOpened(scenario) { it.action == MediaStore.ACTION_IMAGE_CAPTURE }
        compose.theOpenedScreenCloses(scenario, answer = null, ok = true)

        compose.waitForText(words(R.string.meals_camera_gave_no_photo))
        compose.onNode(readsAs(words(R.string.meals_photo_of, "1", "1"))).assertExists()
    }

    /** Android stops Meals in the background while the form is open, and brings it back later with its saved state alone. */
    @Test
    fun aFormThatComesBackAfterAStopSaysThatItsNewPhotosWereNotKept() {
        compose.afterAStopWithANewPhotoInTheForm {
            compose.waitForText(words(R.string.meals_photos_lost))
            compose.onNode(field(words(R.string.meals_what_you_ate))).assert(hasText("Khachapuri"))
            compose.onAllNodes(readsAs(words(R.string.meals_photo_of, "1", "1"))).assertCountEquals(0)
        }
    }

    @Test
    fun choosePhotosAsksThePickerForTheFreePlacesAndAddsWhatItGivesInOrder() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.tap(R.string.meals_choose_photos)

        val picker = compose.waitForOpened(scenario) { it.action == MediaStore.ACTION_PICK_IMAGES }
        assertEquals(4, picker.getIntExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 0))
        val first = document("first.jpg", plate(Color.RED))
        val second = document("second.jpg", plate(Color.BLUE))
        compose.theOpenedScreenCloses(scenario, pickedAnswer(first, second))

        compose.waitFor(readsAs(words(R.string.meals_photo_of, "2", "2")))
        compose.onNode(readsAs(words(R.string.meals_photo_of, "1", "2"))).assert(hasOpenAction)
        compose.tap(hasContentDescription(words(R.string.meals_remove_photo, "1")))
        compose.waitFor(readsAs(words(R.string.meals_photo_of, "1", "1")))
    }

    @Test
    fun aPhotoOpensInThePhotoViewWhoseSaveACopyWritesItIntoTheDocumentChosen() {
        val photo = newPhoto()
        seed { newMeal("Khachapuri", photos = listOf(photo)) }
        start(ready = "Khachapuri")
        compose.tap(rowMatcher("Khachapuri, "))
        compose.tap(readsAs(words(R.string.meals_photo_of, "1", "1")))

        compose.waitFor(hasText(words(R.string.meals_photo_of, "1", "1")) and isHeading())
        compose.waitFor(hasContentDescription(words(R.string.meals_photo_of, "1", "1")) and hasZoomActions)
        compose.tap(hasContentDescription(words(DesignR.string.shk_more_options)))
        compose.tap(R.string.meals_save_copy)
        val create = compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        assertEquals("meal-2026-12-16-1305-1.jpg", create.getStringExtra(Intent.EXTRA_TITLE))
        assertEquals("image/jpeg", create.type)
        val copy = document("copy.jpg")
        compose.theOpenedScreenCloses(scenario, copy)

        compose.waitForText(words(R.string.meals_copy_saved))
        assertEquals(photo.size, TestDocuments.file("copy.jpg").length())
        pressBack()
        compose.waitForText(words(R.string.meals_edit_meal))
    }

    @Test
    fun aPhotoFoundDamagedWhenItIsReadSaysSoInTheFormAndThePhotoViewOffersNoSaveACopy() {
        val second = newPhoto(Color.rgb(40, 140, 80))
        seed { newMeal("Khachapuri", photos = listOf(newPhoto(), second)) }
        // The stream keeps its length, but a byte near its end changed: only a read of the whole photo finds it. The row
        // of Today reads only the first photo, so the form opens with both photos ready.
        val stream = testApp.test.services.repository.store.stream(second.id)
        stream.writeBytes(stream.readBytes().also { it[it.size - 20] = (it[it.size - 20] + 1).toByte() })
        start(ready = "Khachapuri")
        compose.tap(rowMatcher("Khachapuri, "))

        val damaged = words(R.string.meals_damaged)
        compose.waitFor(readsAs("${words(R.string.meals_photo_of, "2", "2")}, $damaged"))
        compose.tap(readsAs("${words(R.string.meals_photo_of, "2", "2")}, $damaged"))

        compose.waitFor(hasText(words(R.string.meals_photo_of, "2", "2")) and isHeading())
        compose.waitForText(damaged)
        assertEquals(
            "Save a copy is not offered",
            0,
            compose.onAllNodes(hasContentDescription(words(DesignR.string.shk_more_options))).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun aPhotoThatCannotBeReadForAMomentIsNotCalledDamagedAndTryAgainShowsIt() {
        seed { newMeal("Khachapuri", photos = listOf(newPhoto())) }
        start(ready = "Khachapuri")
        compose.tap(rowMatcher("Khachapuri, "))
        val name = words(R.string.meals_photo_of, "1", "1")
        compose.waitFor(readsAs(name))
        testApp.test.photosCannotBeRead = true
        compose.tap(readsAs(name))
        compose.waitForText(words(R.string.meals_photo_not_opened))
        compose.waitForTheWork()
        compose.onNode(hasText(words(R.string.meals_damaged))).assertDoesNotExist()

        testApp.test.photosCannotBeRead = false
        compose.tap(R.string.meals_try_again)

        compose.waitFor(hasContentDescription(name) and hasZoomActions)
    }

    @Test
    fun thePhotoViewSaysThatTheDatabaseCannotBeReadUntilItCan() {
        seed { newMeal("Khachapuri", photos = listOf(newPhoto())) }
        start(ready = "Khachapuri")
        compose.tap(rowMatcher("Khachapuri, "))
        val name = words(R.string.meals_photo_of, "1", "1")
        compose.tap(readsAs(name))
        compose.waitFor(hasContentDescription(name) and hasZoomActions)

        refuseThePhotosKeys()
        compose.waitForText(words(R.string.meals_could_not_open))
        compose.onNode(hasText(name) and isHeading()).assertExists()

        acceptThePhotosKeys()
        compose.waitFor(hasContentDescription(name) and hasZoomActions)
    }

    @Test
    fun aPhotoWhoseStreamMovesInWhileItsFormIsOpenShowsAtOnce() {
        val photo = newPhoto()
        seed { newMeal("Khachapuri", photos = listOf(photo)) }
        // The record came through sync, its stream not yet.
        val services = testApp.test.services
        val stream = services.repository.store.stream(photo.id)
        val bytes = stream.readBytes()
        assertTrue(stream.delete())
        start(ready = "Khachapuri")
        compose.tap(rowMatcher("Khachapuri, "))
        val name = words(R.string.meals_photo_of, "1", "1")
        compose.waitFor(readsAs("$name, ${words(R.string.meals_not_on_phone)}"))

        // Sync moves the stream in, as the end of its fetch does.
        stream.writeBytes(bytes)
        services.reader.streamMovedIn(photo.id)

        compose.waitFor(readsAs(name))
        compose.tap(readsAs(name))
        compose.waitFor(hasContentDescription(name) and hasZoomActions)
    }

    @Test
    fun aRowOfADayAndADayOfHistoryShowTheirPhotoOnceItsStreamMovesIn() {
        val lunch = newPhoto(ORANGE)
        val soup = newPhoto(GREEN)
        seed {
            newMeal("Khachapuri", photos = listOf(lunch))
            newMeal("Soup", day = TODAY.minusDays(1), photos = listOf(soup))
        }
        // The records came through sync, their streams not yet.
        val services = testApp.test.services
        val streams = listOf(lunch.id, soup.id).associateWith { services.repository.store.stream(it) }
        val bytes = streams.mapValues { (_, stream) -> stream.readBytes() }
        streams.values.forEach { assertTrue(it.delete()) }
        fun moveIn(id: String) {
            streams.getValue(id).writeBytes(bytes.getValue(id))
            services.reader.streamMovedIn(id)
        }
        start(ready = "Khachapuri")
        val row = rowMatcher("Khachapuri, ")
        // The row has tried its photo, and shows no image.
        compose.waitForTheWork()
        assertFalse("no image while the photo is not here", draws(row, ORANGE))

        moveIn(lunch.id)

        compose.waitUntil(DRAW_MILLIS) { draws(row, ORANGE) }
        compose.tap(destination(words(R.string.meals_history)))
        val day = readsAs("Yesterday, 1 meal, 1 photo")
        compose.waitFor(day)
        compose.waitForTheWork()
        assertFalse("no image while the photo is not here", draws(day, GREEN))

        moveIn(soup.id)

        compose.waitUntil(DRAW_MILLIS) { draws(day, GREEN) }
    }

    // Settings.

    @Test
    fun settingsCountsTheShownPhotosAgainstTheLimit() {
        start()
        compose.tap(hasText(words(R.string.meals_settings)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and !isHeading())
        compose.waitForText(words(R.string.meals_no_photos))
        compose.waitForText(words(R.string.meals_version))
    }

    // Sync.

    /** The screen of the recovery key says what is wrong with the keys, so its row must be there when they cannot be read. */
    @Test
    fun theRowOfTheRecoveryKeyOpensItsScreenAlsoWhileTheKeyFileCannotBeRead() {
        keyFileCannotBeRead("record")
        start()
        compose.tap(destination(words(R.string.meals_settings)))
        compose.waitForSettings()

        compose.tap(readsAs("Recovery key, Could not be read now"))

        scenario.onActivity { activity ->
            assertEquals(SecurityActivity::class.java.name, shadowOf(activity).nextStartedActivity?.component?.className)
        }
    }

    @Test
    fun theSwitchTurnsSyncOnAndThenEachWriteOfMealsPokesTheSyncApp() {
        val sync = testApp.test.syncApp
        sync.passes = true
        sync.answer = SyncAppAnswer.Answered(SyncAppState(true, 0, SyncStop.NONE, 0, filesWaitForUnmetered = false))
        val meal = seed { newMeal("Khachapuri") }
        openSettings()
        compose.tap(SyncR.string.appsync_switch)
        // The meal waits to be sent.
        compose.waitForText(words(SyncR.string.appsync_has_changes))
        assertTrue(runBlocking { testApp.test.services.sync.now()!!.isOn })
        assertEquals("turning on pokes", 1, sync.pokes.get())

        seed { newMeal("Lobio", photos = listOf(newPhoto())) }
        compose.waitUntil(5_000) { sync.pokes.get() == 2 }
        seed { saveMeal(meal, MealChanges(name = "Khachapuri with an egg"), testApp.test.services.snackbars) }
        compose.waitUntil(5_000) { sync.pokes.get() == 3 }
        val undo = seed { checkNotNull(deleteMeal(meal)) }
        compose.waitUntil(5_000) { sync.pokes.get() == 4 }
        seed { check(undo(undo)) }
        compose.waitUntil(5_000) { sync.pokes.get() == 5 }
        val again = seed { checkNotNull(deleteMeal(meal)) }
        compose.waitUntil(5_000) { sync.pokes.get() == 6 }
        // The wipe lets the deletion go.
        seed { wipe(again) }
        compose.waitUntil(5_000) { sync.pokes.get() == 7 }

        // The switch turns it off again. That a write then pokes nothing is checked without timing in DataAppSyncTest of core/sync-client.
        compose.tap(SyncR.string.appsync_switch)
        compose.waitUntil(5_000) { runBlocking { testApp.test.services.sync.now(withLine = false)?.isOn == false } }
    }

    @Test
    fun openSyncShowsOnlyWhileTheSyncAppPasses() {
        openSettings()
        compose.onAllNodes(hasText(words(SyncR.string.appsync_open_sync))).assertCountEquals(0)

        testApp.test.syncApp.passes = true
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.tap(SyncR.string.appsync_open_sync)
        // The Sync app is checked again off the main thread before it opens.
        compose.waitUntil(5_000) {
            var opened: Intent? = null
            scenario.onActivity { opened = shadowOf(it).peekNextStartedActivity() }
            opened != null
        }
        scenario.onActivity { assertEquals("open.sync", shadowOf(it).nextStartedActivity.action) }
    }

    /** Android stops Meals after [before], and brings it back with its saved state alone. [back] runs while Meals shows again. */
    private fun afterAStop(before: (ActivityController<MealsActivity>) -> Unit, back: () -> Unit) {
        val state = Bundle()
        Robolectric.buildActivity(MealsActivity::class.java).setup().use { first ->
            before(first)
            compose.waitForTheWork()
            first.saveInstanceState(state)
        }
        Robolectric.buildActivity(MealsActivity::class.java).setup(state).use { back() }
    }

    /** Goes to History and opens yesterday, which has one meal, Soup. */
    private fun openYesterday() {
        compose.tap(destination(words(R.string.meals_history)))
        compose.tap(readsAs("Yesterday, 1 meal"))
        compose.waitFor(yesterdayIsOpen)
    }

    /** The title of yesterday, open in History. */
    private val yesterdayIsOpen by lazy { hasText(format().fullDate(TODAY.minusDays(1))) and isHeading() }

    /** Starts Meals and goes to Settings, and waits until it shows all of its sections. */
    private fun openSettings() {
        scenario = ActivityScenario.launch(MealsActivity::class.java)
        compose.tap(destination(words(R.string.meals_settings)))
        compose.waitForSettings()
    }

    /** Types a name that is too long, and presses Save twice from the end of the form. Each time the name and its words come into sight. */
    private fun saveATooLongNameTwice() {
        compose.onNode(field(words(R.string.meals_what_you_ate))).performTextReplacement("a".repeat(101))
        repeat(2) {
            scrollToSave()
            compose.onNode(field(words(R.string.meals_what_you_ate))).assertIsNotDisplayed()
            compose.tap(R.string.meals_save)

            compose.waitFor(hasError("A name has at most 100 characters."))
            assertShowsWhole(hasError("A name has at most 100 characters."))
        }
    }

    /** **Save** of the open form. */
    private val save by lazy { hasText(words(R.string.meals_save)) and hasClickAction() }

    /** **Undo** in the window of the form's sheet. */
    private val undoOnTheSheet by lazy {
        hasText(words(DesignR.string.shk_undo)) and hasAnyAncestor(hasAnyDescendant(hasContentDescription(words(DesignR.string.shk_drag_handle))))
    }

    /** Scrolls the open form to its end, where Save is. */
    private fun scrollToSave() {
        compose.onNode(save).performScrollTo()
    }

    /** What [matcher] finds is on the screen from its top to its bottom. */
    private fun assertShowsWhole(matcher: SemanticsMatcher) {
        val node = compose.onNode(matcher).assertIsDisplayed().fetchSemanticsNode()
        assertEquals("Its height on the screen", node.size.height.toFloat(), node.boundsInRoot.height, 1f)
    }

    /** All of [below] shows, and so does all of [above], which ends where it starts or before. */
    private fun assertIsUnder(below: SemanticsMatcher, above: SemanticsMatcher) {
        listOf(below, above).forEach(::assertShowsWhole)
        val top = compose.onNode(below).fetchSemanticsNode().boundsInRoot.top
        val bottom = compose.onNode(above).fetchSemanticsNode().boundsInRoot.bottom
        assertTrue("It starts at $top, and what is above it ends at $bottom", top >= bottom)
    }

    private fun openANewMeal() {
        compose.tap(R.string.meals_add_meal)
        compose.waitForText(words(R.string.meals_new_meal))
    }

    /** Presses the form's **Cancel**, and waits until its sheet is gone. */
    private fun closeTheForm() {
        compose.tap(R.string.meals_cancel)
        compose.waitForGone(field(words(R.string.meals_what_you_ate)))
    }

    /** The field of the hour in the open time picker. */
    private val hourOfThePicker by lazy { field(words(DesignR.string.shk_hour)) }

    /** Opens the date picker of a new meal. It does not take the next day yet. */
    private fun openTheDatePicker() {
        compose.tap(R.string.meals_add_meal)
        compose.tap(rowMatcher("${words(R.string.meals_date)}, "))
        compose.waitFor(nextDay and isNotEnabled())
    }

    /** The clock passes midnight: it is Thursday 17 December 2026. */
    private fun theNextDayComes() {
        testApp.test.clock.nowMillis = THE_TIME.plusDays(1).toInstant(ZoneOffset.UTC).toEpochMilli()
    }

    /** Picks the next day in the open date picker, and waits until the form shows it. */
    private fun pickTheNextDay() {
        compose.tap(nextDay and isEnabled())
        compose.tap(DesignR.string.shk_ok)
        compose.waitFor(readsAs("${words(R.string.meals_date)}, Thu, Dec 17, 2026"))
    }

    /** The day after [THE_TIME] in the date picker. */
    private val nextDay = hasText("Thursday, December 17, 2026", substring = true)

    /** Swipes the form's sheet down, as its drag handle's "Dismiss" does for TalkBack. */
    private fun swipeTheSheetDown() {
        val handle = hasContentDescription(words(DesignR.string.shk_drag_handle))
        compose.waitFor(handle)
        compose.onNode(handle).performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitForIdle()
    }

    private fun pressBack() {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun resolver() = ApplicationProvider.getApplicationContext<Application>().contentResolver

    private fun format() = MealsFormat(ApplicationProvider.getApplicationContext<Application>().resources, Locale.getDefault())

    /** Nothing shows [text]. */
    private fun assertNoText(text: String) {
        compose.waitForIdle()
        assertTrue("$text shows", compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isEmpty())
    }

    /** A row whose tap, as TalkBack offers it, is "Edit". */
    private val hasEditAction = SemanticsMatcher("has the action Edit") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == words(R.string.meals_edit)
    }

    /** A photo whose tap, as TalkBack offers it, is "Open". */
    private val hasOpenAction = SemanticsMatcher("has the action Open") {
        it.config.getOrNull(SemanticsActions.OnClick)?.label == words(R.string.meals_open)
    }

    /**
     * Whether the row that [matcher] finds draws [colour], the plate of its
     * photo, in more than a few pixels: the image of a row has no label, so
     * only what it draws tells. Drawn in software, as
     * `ShkListItemProgressTest` does, since captureToImage sometimes gave a
     * row without what it draws on a canvas.
     */
    private fun draws(matcher: SemanticsMatcher, colour: Int): Boolean {
        val bounds = compose.onNode(matcher).fetchSemanticsNode().boundsInRoot
        lateinit var row: Bitmap
        scenario.onActivity { activity ->
            val content = activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
            row = Bitmap.createBitmap(bounds.width.roundToInt(), bounds.height.roundToInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(row)
            canvas.translate(-bounds.left, -bounds.top)
            content.draw(canvas)
        }
        val pixels = IntArray(row.width * row.height)
        row.getPixels(pixels, 0, row.width, 0, 0, row.width, row.height)
        return pixels.count { pixel ->
            abs(Color.red(pixel) - Color.red(colour)) <= COLOUR_TOLERANCE &&
                abs(Color.green(pixel) - Color.green(colour)) <= COLOUR_TOLERANCE &&
                abs(Color.blue(pixel) - Color.blue(colour)) <= COLOUR_TOLERANCE
        } >= PLATE_PIXELS
    }

    /** An image that offers "Zoom in" and "Zoom out" to TalkBack. */
    private val hasZoomActions = SemanticsMatcher("offers Zoom in and Zoom out") { node ->
        node.config.getOrNull(SemanticsActions.CustomActions)?.map { it.label } == listOf(words(R.string.meals_zoom_in), words(R.string.meals_zoom_out))
    }
}

/** The colours of two plates, far from every colour of the theme. */
private val ORANGE = Color.rgb(200, 120, 40)
private val GREEN = Color.rgb(40, 140, 80)

/** How far a pixel of a decoded, shrunk JPEG may be from its plate's colour, on each channel. */
private const val COLOUR_TOLERANCE = 24

/** How many pixels of a plate's colour show that a row draws its photo. */
private const val PLATE_PIXELS = 50

/** How long a file may take to go. It goes at once, but a busy machine can be slow. */
private const val GONE_MILLIS = 30_000L

/** How long a row may take to decode its photo once the stream is here. */
private const val DRAW_MILLIS = 5_000L

/** A phone, close to the Pixel 9 Pro, as in the screenshots. */
private const val PHONE = "w411dp-h914dp-normal-long-notround-port-420dpi"

/** A phone held sideways: medium width and little height. */
private const val SIDEWAYS_PHONE = "w800dp-h360dp-normal-long-notround-land-420dpi"
