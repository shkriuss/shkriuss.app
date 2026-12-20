package app.shkriuss.meals

import android.content.Intent
import android.graphics.Color
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.feature.meals.MealKind
import app.shkriuss.feature.meals.R
import app.shkriuss.feature.meals.data.MealEntity
import app.shkriuss.feature.meals.data.PhotoEntity
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.shkriuss.core.design.R as DesignR

/**
 * Screenshots of every screen, sheet, dialog and menu of Meals
 * (docs/apps/meals/spec.md, "Screens"), also as they show when the
 * database cannot be read or refuses a write, a photo is not on this
 * phone or is being made, and the snackbars, in the four standard
 * configurations: phone light at font scale 1.0, phone dark at 2.0,
 * tablet light at 2.0 and tablet dark at 1.0. Each starts the real
 * activity with the app lock off, on a database written as the user
 * would have, on Wednesday 16 December 2026 at 13:05, with the 24-hour
 * clock of the spec's examples.
 *
 * A list is captured to its end, in parts, and so is the form, a bottom
 * sheet at every width. On the phone a day of History is in place of
 * History; on the tablet it is beside it. A dialog, a menu or the photo
 * view is captured once, over the screen. A screenshot with photos waits
 * until they are decoded.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedMealsApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MealsScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    private var scenario: ActivityScenario<MealsActivity>? = null

    /** Holds a document that is being read or written, so that what waits for it stays. Opened again at the end of the test. */
    private val held = CountDownLatch(1)

    @After
    fun closeTheScreen() {
        held.countDown()
        TestDocuments.onOpen = {}
        scenario?.close()
    }

    // Today.

    @Test
    fun todayEmpty() {
        start()
        compose.captureWholeScreen("TodayEmpty", config)
    }

    /** Four meals of today, the first with a long name, two with photos, and a snack without a name. */
    @Test
    fun today() {
        seedToday()
        start(ready = "Tea")
        compose.waitFor(rowMatcher("$LONG_NAME, "))
        compose.waitForTheWork()
        compose.captureWholeScreen("Today", config, LIST)
    }

    /** What Today says when the database cannot be read. */
    @Test
    fun todayWhenTheDatabaseCannotBeRead() {
        seed { newMeal("Tea", MealKind.BREAKFAST, minute = 8 * 60) }
        start(ready = "Tea")
        refuseReadsOf(MealEntity.TABLE)
        compose.waitForText(words(R.string.meals_could_not_open))
        compose.captureWholeScreen("TodayCouldNotOpen", config)
    }

    // History and a day.

    @Test
    fun historyEmpty() {
        start()
        openHistory()
        compose.waitForText(words(R.string.meals_no_meals_yet))
        compose.captureWholeScreen("HistoryEmpty", config)
    }

    /** Today, Yesterday, days of this year and one of last year, with the first photo of each day. */
    @Test
    fun history() {
        seedHistory()
        start(ready = "Tea")
        openHistory()
        compose.waitFor(readsAs("Yesterday, 2 meals, 2 photos"))
        compose.waitForTheWork()
        compose.captureWholeScreen("History", config, LIST)
    }

    @Test
    fun historyWhenTheDatabaseCannotBeRead() {
        seedHistory()
        start(ready = "Tea")
        openHistory()
        compose.waitFor(readsAs("Yesterday, 2 meals, 2 photos"))
        refuseReadsOf(MealEntity.TABLE)
        compose.waitForText(words(R.string.meals_could_not_open))
        compose.captureWholeScreen("HistoryCouldNotOpen", config)
    }

    /** Yesterday, open from History: its title is its full date, and Add a meal adds to it. */
    @Test
    fun aDayOfHistory() {
        seedHistory()
        start(ready = "Tea")
        openHistory()
        compose.tap(readsAs("Yesterday, 2 meals, 2 photos"))
        compose.waitFor(rowMatcher("Soup, "))
        compose.waitForTheWork()
        compose.captureWholeScreen("Day", config, LIST.takeIf { config.device == ScreenshotConfig.Device.Phone })
    }

    // The meal form.

    /** A new meal from Today: Lunch at 13:05 today, with no photo yet. */
    @Test
    fun aNewMeal() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.waitForText(words(R.string.meals_new_meal))
        compose.captureWholeWindows("NewMeal", config, FORM)
    }

    /** A meal open to edit: three photos and a note, with Delete. */
    @Test
    fun aMealOpenToEdit() {
        val photos = listOf(newPhoto(Color.rgb(200, 120, 40)), newPhoto(Color.rgb(40, 140, 80)), newPhoto(Color.rgb(60, 90, 200)))
        seed { newMeal("Khachapuri", photos = photos, note = "At the café on the corner, with Nino.") }
        start(ready = "Khachapuri")
        openTheForm("Khachapuri")
        compose.captureWholeWindows("EditMeal", config, FORM)
    }

    /** Save with a name and a note that are too long: both say why. */
    @Test
    fun theFormWithItsErrors() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.waitFor(field(words(R.string.meals_what_you_ate)))
        compose.onNode(field(words(R.string.meals_what_you_ate))).performTextInput("Khachapuri ".repeat(10))
        compose.onNode(field(words(R.string.meals_note))).performTextInput("A long note about the market. ".repeat(17))
        compose.tap(R.string.meals_save)
        compose.waitFor(hasError("A name has at most 100 characters."))
        compose.captureWholeWindows("FormErrors", config, FORM)
    }

    /** A save the database refuses: "Could not save the meal. Try again." above the buttons, and the form stays with what was typed. */
    @Test
    fun theFormWhenTheDatabaseRefuses() {
        start()
        refuseWritesTo(MealEntity.TABLE)
        compose.tap(R.string.meals_add_meal)
        compose.waitFor(field(words(R.string.meals_what_you_ate)))
        compose.onNode(field(words(R.string.meals_what_you_ate))).performTextInput("Khachapuri")
        compose.tap(R.string.meals_save)
        compose.waitForText(words(R.string.meals_not_saved))
        compose.captureWholeWindows("FormNotSaved", config, FORM)
    }

    /** The form while the database cannot be read: "Could not open your meals.", and the form keeps what it holds. */
    @Test
    fun theFormWhenTheDatabaseCannotBeRead() {
        seed { newMeal("Khachapuri", photos = listOf(newPhoto())) }
        start(ready = "Khachapuri")
        openTheForm("Khachapuri")
        refuseReadsOf(PhotoEntity.TABLE)
        compose.waitFor(hasText(words(R.string.meals_could_not_open)) and hasAnyAncestor(hasAnyDescendant(hasText(words(R.string.meals_save)))))
        compose.captureWholeWindows("FormCouldNotOpen", config, FORM)
    }

    /** A photo whose stream is not on this phone, as after a restore that could not move it in: "Not on this phone" under it. */
    @Test
    fun theFormWithAPhotoNotOnThisPhone() {
        val gone = newPhoto(Color.BLUE)
        seed { newMeal("Khachapuri", photos = listOf(newPhoto(), gone)) }
        removeTheStreamOf(gone.id)
        start(ready = "Khachapuri")
        openTheForm("Khachapuri")
        // The words under the square are read with it, as one item.
        compose.waitFor(readsAs("${words(R.string.meals_photo_of, "2", "2")}, ${words(R.string.meals_not_on_phone)}"))
        compose.waitForTheWork()
        compose.captureWholeWindows("FormNotOnPhone", config, FORM)
    }

    /** A photo being made from the picker: a square with a progress circle, "Adding a photo", and Take a photo, Choose photos and Save off. */
    @Test
    fun theFormWhileAPhotoIsMade() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.tap(R.string.meals_choose_photos)
        val shown = checkNotNull(scenario)
        compose.waitForOpened(shown) { it.action == MediaStore.ACTION_PICK_IMAGES }
        val picked = document("plate.jpg", plate(Color.RED))
        // The storage does not answer, so the photo stays in the making.
        TestDocuments.onOpen = { held.await() }
        compose.theOpenedScreenCloses(shown, pickedAnswer(picked))
        compose.waitFor(hasContentDescription(words(R.string.meals_adding_photo)) or hasText(words(R.string.meals_adding_photo)))
        compose.captureWholeWindows("FormMakingPhoto", config, FORM)
    }

    /** A picked document that is no photo: the snackbar says so on the sheet, over the form. */
    @Test
    fun theSnackbarOnTheSheet() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.tap(R.string.meals_choose_photos)
        val shown = checkNotNull(scenario)
        compose.waitForOpened(shown) { it.action == MediaStore.ACTION_PICK_IMAGES }
        compose.theOpenedScreenCloses(shown, pickedAnswer(document("notes.jpg", "Not a photo".toByteArray())))
        compose.waitForText(words(R.string.meals_cannot_decode), substring = true)
        compose.waitForTheWork()
        captureWindows("FormSnackbar")
    }

    /** "Discard your changes?" after a swipe down of a changed form. */
    @Test
    fun theQuestionBeforeAChangedFormCloses() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.waitFor(field(words(R.string.meals_what_you_ate)))
        compose.onNode(field(words(R.string.meals_what_you_ate))).performTextInput("Khachapuri")
        compose.onNode(hasContentDescription(words(DesignR.string.shk_drag_handle))).performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitForText(words(R.string.meals_discard_question))
        captureWindows("DiscardQuestion")
    }

    /**
     * The date picker of the form, on today. Today is 15 June 2100 here,
     * a month that is never the real today, which Material's picker marks
     * in the month it shows.
     */
    @Test
    fun theDatePickerOfTheForm() {
        testApp.test.clock.nowMillis = LocalDateTime.of(2100, 6, 15, 13, 5).toInstant(ZoneOffset.UTC).toEpochMilli()
        start()
        compose.tap(R.string.meals_add_meal)
        compose.tap(rowMatcher("${words(R.string.meals_date)}, "))
        compose.waitForText(words(DesignR.string.shk_ok))
        captureWindows("DatePicker")
    }

    @Test
    fun theTimePickerOfTheForm() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.tap(rowMatcher("${words(R.string.meals_time)}, "))
        compose.waitFor(field(words(DesignR.string.shk_hour)))
        captureWindows("TimePicker")
    }

    /** A time that has not come yet: the time picker says so and stays. */
    @Test
    fun theTimePickerWithATimeThatHasNotComeYet() {
        start()
        compose.tap(R.string.meals_add_meal)
        compose.tap(rowMatcher("${words(R.string.meals_time)}, "))
        compose.waitFor(field(words(DesignR.string.shk_hour)))
        compose.onNode(field(words(DesignR.string.shk_hour))).performTextReplacement("23")
        compose.tap(DesignR.string.shk_ok)
        compose.waitForText(words(R.string.meals_time_later))
        captureWindows("TimeLater")
    }

    // The photo view.

    @Test
    fun thePhotoView() {
        openThePhotoView(2)
        compose.waitFor(hasContentDescription(words(R.string.meals_photo_of, "2", "3")) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
        compose.waitForTheWork()
        captureWindows("PhotoView")
    }

    /** The menu of the photo view: Save a copy. */
    @Test
    fun theMenuOfThePhotoView() {
        openThePhotoView(1)
        compose.waitForTheWork()
        compose.tap(hasContentDescription(words(DesignR.string.shk_more_options)))
        compose.waitForText(words(R.string.meals_save_copy))
        captureWindows("PhotoViewMenu")
    }

    /** A photo that is not on this phone, open in the photo view: the words in its place, and no menu. */
    @Test
    fun thePhotoViewOfAPhotoNotOnThisPhone() {
        val gone = newPhoto(Color.BLUE)
        seed { newMeal("Khachapuri", photos = listOf(gone)) }
        removeTheStreamOf(gone.id)
        start(ready = "Khachapuri")
        openTheForm("Khachapuri")
        compose.tap(readsAs("${words(R.string.meals_photo_of, "1", "1")}, ${words(R.string.meals_not_on_phone)}"))
        compose.waitFor(hasText(words(R.string.meals_photo_of, "1", "1")) and isHeading())
        compose.waitForText(words(R.string.meals_not_on_phone))
        captureWindows("PhotoViewNotOnPhone")
    }

    /** "Saving a copy" while the place chosen takes the copy. */
    @Test
    fun theProgressDialogOfSaveACopy() {
        openThePhotoView(1)
        compose.tap(hasContentDescription(words(DesignR.string.shk_more_options)))
        compose.tap(R.string.meals_save_copy)
        val shown = checkNotNull(scenario)
        compose.waitForOpened(shown) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        // The storage does not answer, so "Saving a copy" stays on screen.
        TestDocuments.onOpen = { held.await() }
        compose.theOpenedScreenCloses(shown, Intent().setData(document("copy.jpg")))
        compose.waitForText(words(R.string.meals_saving_copy))
        captureWindows("SavingCopy")
    }

    // Settings.

    /** Settings with three photos: their count and size, of the 2 GB that Meals keeps. */
    @Test
    fun settings() {
        seed { newMeal("Khachapuri", photos = listOf(newPhoto(), newPhoto(Color.BLUE), newPhoto(Color.GREEN))) }
        start(ready = "Khachapuri")
        openSettings()
        compose.waitForText(" of 2 GB", substring = true)
        compose.captureWholeScreen("Settings", config)
    }

    @Test
    fun settingsWithNoPhotos() {
        start()
        openSettings()
        compose.waitForText(words(R.string.meals_no_photos))
        compose.captureWholeScreen("SettingsNoPhotos", config)
    }

    /** The photos cannot be counted: the words in their section, and About stays. */
    @Test
    fun settingsWhenTheDatabaseCannotBeRead() {
        seed { newMeal("Khachapuri", photos = listOf(newPhoto())) }
        start(ready = "Khachapuri")
        openSettings()
        compose.waitForText(" of 2 GB", substring = true)
        refuseReadsOf(PhotoEntity.TABLE)
        compose.waitForText(words(R.string.meals_could_not_open))
        compose.captureWholeScreen("SettingsCouldNotOpen", config)
    }

    // Snackbars.

    /** Today right after Delete, with "Meal deleted" and Undo at the bottom. */
    @Test
    fun theSnackbarOfDelete() {
        seedToday()
        start(ready = "Tea")
        openTheForm("Tea")
        compose.tap(R.string.meals_delete)
        compose.waitForText(words(R.string.meals_meal_deleted))
        compose.waitForGone(rowMatcher("Tea, "))
        compose.waitForTheWork()
        captureWindows("MealDeleted")
    }

    /** Opens the form of the meal [name] of Today, and waits until its photos are decoded. */
    private fun openTheForm(name: String) {
        compose.tap(rowMatcher("$name, "))
        compose.waitForText(words(R.string.meals_edit_meal))
        compose.waitForTheWork()
    }

    /** Starts Meals with Khachapuri and three photos, opens its form, then its photo [number] in the photo view. */
    private fun openThePhotoView(number: Int) {
        val photos = listOf(newPhoto(Color.rgb(200, 120, 40)), newPhoto(Color.rgb(40, 140, 80)), newPhoto(Color.rgb(60, 90, 200)))
        seed { newMeal("Khachapuri", photos = photos) }
        start(ready = "Khachapuri")
        openTheForm("Khachapuri")
        compose.tap(readsAs(words(R.string.meals_photo_of, "$number", "3")))
        compose.waitFor(hasText(words(R.string.meals_photo_of, "$number", "3")) and isHeading())
    }

    private fun openHistory() = compose.tap(DESTINATION(words(R.string.meals_history)))

    private fun openSettings() = compose.tap(DESTINATION(words(R.string.meals_settings)))

    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureWindows(name: String) {
        compose.waitForIdle()
        captureScreenRoboImage("src/test/screenshots/${name}_${config.name}.png")
    }

    /** Starts Meals on Today, and waits until it shows [ready]. The clock of the phone is the 24-hour one of the spec's examples. */
    private fun start(ready: String = words(R.string.meals_no_meals_today)) {
        use24HourClock()
        pickerDocuments()
        scenario = ActivityScenario.launch(MealsActivity::class.java)
        compose.waitForText(ready)
    }

    /** Today: tea at 08:00; a lunch with a long name and two photos; a snack without a name and a photo; a dinner a minute ago. */
    private fun seedToday() {
        val lunch = listOf(newPhoto(Color.rgb(200, 120, 40)), newPhoto(Color.rgb(40, 140, 80)))
        val snack = listOf(newPhoto(Color.rgb(60, 90, 200)))
        seed {
            newMeal("Tea", MealKind.BREAKFAST, minute = 8 * 60)
            newMeal(LONG_NAME, MealKind.LUNCH, minute = 12 * 60 + 30, photos = lunch)
            newMeal("", MealKind.SNACK, minute = 11 * 60 + 15, photos = snack)
            newMeal("Salad", MealKind.DINNER, minute = FIVE_PAST_ONE - 1)
        }
    }

    /** Today's tea; yesterday's soup with a photo and bread with another; days of December, one of June, and one of last year. */
    private fun seedHistory() {
        val soup = listOf(newPhoto(Color.rgb(200, 120, 40)))
        val bread = listOf(newPhoto(Color.rgb(40, 140, 80)))
        seed {
            newMeal("Tea", MealKind.BREAKFAST, minute = 8 * 60)
            newMeal("Soup", day = TODAY.minusDays(1), photos = soup)
            newMeal("Bread", MealKind.DINNER, day = TODAY.minusDays(1), minute = 19 * 60, photos = bread)
            newMeal("Porridge", MealKind.BREAKFAST, day = TODAY.minusDays(3), minute = 9 * 60)
            newMeal("Lobio", day = TODAY.minusDays(10))
            newMeal("Churchkhela", MealKind.SNACK, day = LocalDate.of(2026, 6, 2), minute = 16 * 60)
            newMeal("Pkhali", MealKind.DINNER, day = LocalDate.of(2025, 12, 31), minute = 21 * 60)
        }
    }

    companion object {
        /** A name of 100 letters, the most a name has. */
        private val LONG_NAME = "Khachapuri with a fried egg and butter, shared at the table with the whole family on a cold day".padEnd(100, '.')

        /** The form, in its sheet: the part that scrolls and holds Save. */
        private val FORM
            get() = hasScrollAction() and hasAnyDescendant(hasText(words(R.string.meals_save)))

        /** A list of rows, not the navigation rail beside it on a tablet, which has a scroll action too. */
        private val IS_A_LIST = SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo)

        /** The list of Today, of History, or of an open day on a phone. */
        private val LIST = hasScrollAction() and IS_A_LIST

        /** A destination of the navigation bar or rail, named [name]. */
        @Suppress("FunctionName")
        private fun DESTINATION(name: String) =
            hasText(name) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected) and !isHeading()

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
