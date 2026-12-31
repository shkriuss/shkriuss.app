package app.shkriuss.meals

import android.content.Intent
import android.graphics.Color
import android.net.Uri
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
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.security.SecurityHost
import app.shkriuss.core.sync.CourierCall
import app.shkriuss.core.sync.ExportRequest
import app.shkriuss.core.sync.R as SyncR
import app.shkriuss.core.sync.SyncAppAnswer
import app.shkriuss.core.sync.SyncAppState
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.sync.SyncStop
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.findDamaged
import app.shkriuss.core.testing.giveTheAppARecoveryKey
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.keysOfOtherWords
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.otherRecord
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.putChangesAside
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.putLostAside
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.theOpenedScreenCloses
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.waitUntilDrawn
import app.shkriuss.core.testing.words
import app.shkriuss.feature.meals.KeysViewModel
import app.shkriuss.feature.meals.MealKind
import app.shkriuss.feature.meals.MealsServices
import app.shkriuss.feature.meals.R
import app.shkriuss.feature.meals.data.MealEntity
import app.shkriuss.feature.meals.data.MealsDatabase
import app.shkriuss.feature.meals.data.PhotoEntity
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.io.FileNotFoundException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshots of every screen, sheet, dialog and menu of Meals
 * (docs/apps/meals/spec.md, "Screens"), also as they show when the
 * database cannot be read or refuses a write, a photo is not on this
 * phone, is being made or cannot be read, the snackbars, the sections Backup, Sync and
 * Security of Settings with every dialog of a backup and a restore, and
 * Licences, in the four standard configurations: phone light at font
 * scale 1.0, phone dark at 2.0, tablet light at 2.0 and tablet dark at
 * 1.0. Each starts the real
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

    /** An open day whose last meal went while it was open: "No meals on this day." */
    @Test
    fun aDayOfHistoryWithNoMeals() {
        val soup = seed { newMeal("Soup", day = TODAY.minusDays(1)) }
        start()
        openHistory()
        compose.tap(readsAs("Yesterday, 1 meal"))
        compose.waitFor(rowMatcher("Soup, "))
        seed { deleteMeal(soup) }
        compose.waitForText(words(R.string.meals_no_meals_on_day))
        compose.waitForTheWork()
        compose.captureWholeScreen("DayEmpty", config)
    }

    /** What an open day says when the database cannot be read: its title stays its date. */
    @Test
    fun aDayOfHistoryWhenTheDatabaseCannotBeRead() {
        seed { newMeal("Soup", day = TODAY.minusDays(1)) }
        start()
        openHistory()
        compose.tap(readsAs("Yesterday, 1 meal"))
        compose.waitFor(rowMatcher("Soup, "))
        refuseReadsOf(MealEntity.TABLE)
        compose.waitForText(words(R.string.meals_could_not_open))
        compose.waitForTheWork()
        compose.captureWholeScreen("DayCouldNotOpen", config)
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

    /** Save with a name and a note that are too long, and a time that has not come yet: each says why. */
    @Test
    fun theFormWithItsErrors() {
        compose.openAMealWithATimeThatHasNotComeYet(start = ::start)
        compose.onNode(field(words(R.string.meals_what_you_ate))).performTextReplacement("Khachapuri ".repeat(10))
        compose.onNode(field(words(R.string.meals_note))).performTextInput("A long note about the market. ".repeat(17))
        compose.tap(R.string.meals_save)
        compose.waitFor(hasError("A name has at most 100 characters."))
        compose.captureWholeWindows("FormErrors", config, FORM)
    }

    /** Android stopped Meals while the form held a new photo: the form comes back without it, and says so. */
    @Test
    fun theFormWhoseNewPhotosWereNotKept() {
        use24HourClock()
        pickerDocuments()
        compose.afterAStopWithANewPhotoInTheForm {
            compose.waitForText(words(R.string.meals_photos_lost))
            compose.captureWholeWindows("FormPhotosLost", config, FORM)
        }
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
     *
     * Meals reads the moved clock before the screen starts, so Today
     * starts on 15 June 2100. Otherwise Today would start on the day that
     * Meals read when the test's services were made, 16 December 2026,
     * and move to 15 June 2100 as soon as Meals reads the clock again.
     * That cancels Today's first read, which opens the database. Room then
     * counts the database as set up but drops the connection it opened,
     * so the next read opens a new database in memory, empty, and Room
     * does not create its tables again: every read fails, and Today says
     * "Could not open your meals." instead of "No meals yet today."
     */
    @Test
    fun theDatePickerOfTheForm() {
        testApp.test.clock.nowMillis = LocalDateTime.of(2100, 6, 15, 13, 5).toInstant(ZoneOffset.UTC).toEpochMilli()
        testApp.test.services.today.check()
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

    /** The storage fails the read of the photo: the words say nothing of the photo itself, and Try again reads it again. */
    @Test
    fun thePhotoViewWhenThePhotoCannotBeRead() {
        seed { newMeal("Khachapuri", photos = listOf(newPhoto())) }
        start(ready = "Khachapuri")
        openTheForm("Khachapuri")
        testApp.test.photosCannotBeRead = true
        compose.tap(readsAs(words(R.string.meals_photo_of, "1", "1")))
        compose.waitForText(words(R.string.meals_photo_not_opened))
        compose.waitForTheWork()
        captureWindows("PhotoViewNotOpened")
    }

    /** The database fails while a photo is open in the photo view: "Could not open your meals." */
    @Test
    fun thePhotoViewWhenTheDatabaseCannotBeRead() {
        openThePhotoView(1)
        compose.waitForTheWork()
        refuseThePhotosKeys()
        compose.waitForText(words(R.string.meals_could_not_open))
        captureWindows("PhotoViewCouldNotOpen")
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
        compose.theOpenedScreenCloses(shown, document("copy.jpg"))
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
        compose.captureWholeScreen("Settings", config, SETTINGS)
    }

    @Test
    fun settingsWithNoPhotos() {
        start()
        openSettings()
        compose.waitForText(words(R.string.meals_no_photos))
        compose.captureWholeScreen("SettingsNoPhotos", config, SETTINGS)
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
        compose.captureWholeScreen("SettingsCouldNotOpen", config, SETTINGS)
    }

    // Backup, Security and Licences.

    /** With the app lock on, its row says "On". */
    @Test
    @Config(application = AppLockOnMealsApp::class)
    fun settingsWithTheAppLockOn() {
        startInSettings()
        compose.waitFor(hasContentDescription("App lock, On"))
        compose.captureWholeScreen("SettingsAppLockOn", config, SETTINGS)
    }

    @Test
    @Config(application = NewMealsApp::class)
    fun settingsWithNoRecoveryKey() {
        startInSettings()
        compose.captureWholeScreen("SettingsNoRecoveryKey", config, SETTINGS)
    }

    @Test
    @Config(application = StoppedSetupMealsApp::class)
    fun settingsAfterASetupThatStopped() {
        startInSettings()
        compose.captureWholeScreen("SettingsSetupNotFinished", config, SETTINGS)
    }

    /** While Android cannot read the key file that says whether Meals has its keys, the row says so, and every section shows. */
    @Test
    fun settingsWhenTheRecoveryKeyCannotBeRead() {
        keyFileCannotBeRead("record")
        startInSettings()
        compose.waitFor(hasContentDescription("Recovery key, Could not be read now"))
        compose.captureWholeScreen("SettingsKeyNotRead", config, SETTINGS)
    }

    /**
     * While nobody can tell whether the app lock is on, its row says
     * "Needs repair", as the app lock screen does. The first bytes of the
     * file that says so are cut off while Settings shows, and Settings
     * reads the keys again, as on the way back from a screen of the
     * recovery key. Leaving Meals would lock it.
     */
    @Test
    fun settingsWhenTheAppLockCannotBeRead() {
        startInSettings()
        val fileKey = File(RuntimeEnvironment.getApplication().filesDir, "shk-keys/file-key")
        fileKey.writeBytes(fileKey.readBytes().copyOf(4))
        checkNotNull(scenario).onActivity { ViewModelProvider(it)[KeysViewModel::class.java].refresh() }
        compose.waitFor(hasContentDescription("App lock, Needs repair"))
        compose.captureWholeScreen("SettingsAppLockNeedsRepair", config, SETTINGS)
    }

    // Sync.

    @Test
    fun settingsWithSyncOn() {
        syncOn(SyncAppAnswer.Answered(SyncAppState(true, syncedAt(hoursBefore = 2), SyncStop.NONE, 0, false)))
        startInSettings()
        compose.waitForText(words(SyncR.string.appsync_synced, "today at 11:05"))
        compose.captureWholeScreen("SettingsSyncOn", config, SETTINGS)
    }

    /**
     * Meals' own line: Files on mobile data is off in Sync, the phone's
     * network is metered now, and Meals' last answer to the Sync app had a
     * photo whose stream waits to be sent. The test plays the Sync app's
     * calls of a run.
     */
    @Test
    fun settingsWithSyncOnAndPhotosThatWaitForWiFi() {
        syncOn(SyncAppAnswer.Answered(SyncAppState(true, syncedAt(hoursBefore = 2), SyncStop.NONE, 0, true)))
        val client = testApp.test.services.syncClient
        val call = CourierCall(
            1,
            SyncId(ByteArray(16) { 1 }),
            SyncId(ByteArray(16) { 2 }),
            SyncId(ByteArray(16) { 3 }),
            (testApp as SecurityHost).crypto.records.keyIds().current,
        )
        // The first call starts a comparison of everything; a meal added then is an ordinary change.
        runBlocking { client.status(call) }
        seed { newMeal("Khachapuri", photos = listOf(newPhoto())) }
        runBlocking {
            // The export lists the photo's stream to send, and the photo's record waits for it.
            client.export(call, ExportRequest(comparison = false, mostRecords = 100, mostBytes = 524_288))
            check(client.status(call).hasStreamsToMove)
        }
        start(ready = "Khachapuri")
        openSettings()
        compose.waitForText(words(SyncR.string.appsync_files_wait))
        compose.waitForText(" of 2 GB", substring = true)
        compose.captureWholeScreen("SettingsSyncFilesWait", config, SETTINGS)
    }

    @Test
    fun settingsWithSyncOnAndNoSyncApp() {
        syncOn(SyncAppAnswer.NotInstalled, passes = false)
        startInSettings()
        compose.waitForText(words(SyncR.string.appsync_install, "Meals"))
        compose.captureWholeScreen("SettingsSyncNoSyncApp", config, SETTINGS)
    }

    @Test
    @Config(application = NewMealsApp::class)
    fun theDialogWhenTheRecoveryKeyIsFirstNeededForSync() {
        startInSettings()
        compose.tap(SyncR.string.appsync_switch)
        compose.waitForText(words(SecurityR.string.sec_first_need_sync_text))
        captureWindows("FirstNeedSync")
    }

    /** Sync is on in Meals, and the Sync app [passes] the check and answers [answer]. */
    private fun syncOn(answer: SyncAppAnswer, passes: Boolean = true) {
        testApp.test.syncApp.answer = answer
        testApp.test.syncApp.passes = passes
        runBlocking { testApp.test.services.sync.setOn(true) }
    }

    /** When a run of Sync ended well, [hoursBefore] hours before [THE_TIME], in milliseconds. */
    private fun syncedAt(hoursBefore: Long): Long = THE_TIME.minusHours(hoursBefore).toInstant(ZoneOffset.UTC).toEpochMilli()

    /** With the sentence about a recovery key made in another app. */
    @Test
    @Config(application = NewMealsApp::class)
    fun theDialogWhenTheRecoveryKeyIsFirstNeededForABackup() {
        startInSettings()
        compose.tap(BackupR.string.backup_make_backup)
        compose.waitForText(words(SecurityR.string.sec_first_need_set_up_title))
        captureWindows("FirstNeedBackup")
    }

    /** With the bar and the percent, before a backup is written. */
    @Test
    fun theProgressDialogWhileThePhotosAreChecked() {
        seedTwoMeals()
        startInSettings(ready = "Khachapuri")
        // As if Meals were away: the look through the photos waits before its first one.
        val services = testApp.test.services
        services.onScreen(false)
        try {
            pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT)
            compose.waitFor(
                hasContentDescription(words(R.string.meals_backup_checking_photos)) and
                    SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "0%"),
            )
            captureWindows("BackupCheckingPhotos")
        } finally {
            services.onScreen(true)
        }
        // The backup ends before the test does.
        compose.waitForText(words(BackupR.string.backup_written_title))
    }

    @Test
    fun theProgressDialogWhileABackupIsWritten() {
        startInSettings()
        // The storage does not answer, so "Writing the backup" stays on screen.
        TestDocuments.onOpen = { held.await() }
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT)
        compose.waitForText(words(BackupR.string.backup_writing))
        captureWindows("BackupWriting")
    }

    /** With one photo that is not on this phone, so the dialog says that it is not in the backup. */
    @Test
    fun theDialogWhenABackupIsWrittenAndChecked() {
        val gone = newPhoto(Color.rgb(60, 90, 200))
        seedTwoMeals()
        seed { newMeal("Tea", MealKind.BREAKFAST, minute = 8 * 60, photos = listOf(gone)) }
        removeTheStreamOf(gone.id)
        startInSettings(ready = "Khachapuri")
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT)
        compose.waitForText(words(BackupR.string.backup_written_title))
        captureWindows("BackupWritten")
    }

    /** The wipe before the backup could not write, as on a full disk: no backup was made. */
    @Test
    fun theDialogWhenTheWipeBeforeABackupFails() {
        seed { deleteMeal(newMeal("Khachapuri", note = "With an egg")) }
        startInSettings()
        refuseWritesTo(MealEntity.TABLE)
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT)
        compose.waitForText(words(R.string.meals_backup_not_wiped_text))
        captureWindows("BackupNotWiped")
    }

    /** A photo added before the recovery key, whose key is damaged: it cannot move to the recovery key, and no backup is made. */
    @Test
    @Config(application = NewMealsApp::class)
    fun theDialogWhenAPhotoKeyCannotMoveYet() {
        val photo = newPhoto()
        seed { newMeal("Khachapuri", photos = listOf(photo)) }
        damageTheKeyOf(photo.id)
        giveTheAppARecoveryKey()
        startInSettings(ready = "Khachapuri")
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT)
        compose.waitForText(words(R.string.meals_backup_photos_moving_text))
        captureWindows("BackupPhotosMoving")
    }

    /** Meals cannot use its keys once the place for the backup is picked. */
    @Test
    fun theDialogWhenABackupHasNoKeys() {
        startInSettings()
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT) { keyFileCannotBeRead("backup") }
        compose.waitForText(words(BackupR.string.backup_no_keys_text, "Meals"))
        captureWindows("BackupNoKeys")
    }

    @Test
    fun theDialogWhenABackupCannotBeWritten() {
        seedTwoMeals()
        startInSettings(ready = "Khachapuri")
        TestDocuments.onOpen = { mode -> if (mode == "wt") throw FileNotFoundException("the storage app refuses") }
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT)
        compose.waitForText(words(BackupR.string.backup_not_written_text))
        captureWindows("BackupNotWritten")
    }

    @Test
    fun theDialogWhenABackupIsWrittenButCannotBeReadAgain() {
        seedTwoMeals()
        startInSettings(ready = "Khachapuri")
        TestDocuments.onOpen = { mode -> if (mode == "r") throw FileNotFoundException("the storage app refuses to read") }
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT)
        compose.waitForText(words(BackupR.string.backup_not_checked_title))
        captureWindows("BackupNotChecked")
    }

    @Test
    fun theDialogWhenABackupIsWrittenButFailsItsCheck() {
        seedTwoMeals()
        startInSettings(ready = "Khachapuri")
        // The storage loses the end of the file between the write and the check.
        TestDocuments.onOpen = { mode ->
            if (mode == "r") {
                val file = TestDocuments.file(BACKUP_NAME)
                file.writeBytes(file.readBytes().dropLast(10).toByteArray())
            }
        }
        pick(BackupR.string.backup_make_backup, Intent.ACTION_CREATE_DOCUMENT)
        compose.waitForText(words(BackupR.string.backup_not_usable_title))
        captureWindows("BackupNotUsable")
    }

    @Test
    fun theProgressDialogWhileAFileIsChecked() {
        seedTwoMeals()
        start(ready = "Khachapuri")
        val backup = writeABackup()
        // The storage does not answer, so "Checking the backup" stays on screen. Then the read fails, and nothing changes.
        TestDocuments.onOpen = { mode ->
            if (mode == "r") {
                held.await()
                throw FileNotFoundException("the test has ended")
            }
        }
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_checking))
        captureWindows("BackupChecking")
    }

    @Test
    fun theQuestionBeforeARestore() {
        seedTwoMeals()
        start(ready = "Khachapuri")
        val backup = writeABackup()
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        captureWindows("RestoreQuestion")
    }

    @Test
    fun theProgressDialogWhileABackupIsRestored() {
        seedTwoMeals()
        start(ready = "Khachapuri")
        val backup = writeABackup()
        // The first read is the check before the question. The storage does not answer the next one, the restore, so
        // "Restoring the backup" stays on screen. Then the read fails, and nothing changes.
        val reads = AtomicInteger()
        TestDocuments.onOpen = { mode ->
            if (mode == "r" && reads.incrementAndGet() > 1) {
                held.await()
                throw FileNotFoundException("the test has ended")
            }
        }
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restoring))
        captureWindows("BackupRestoring")
    }

    @Test
    fun theDialogWhenABackupIsRestored() {
        seedTwoMeals()
        start(ready = "Khachapuri")
        val backup = writeABackup()
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_restored_title))
        captureWindows("BackupRestored")
    }

    /** A folder stands where the stream of a photo goes, so the photo cannot move in: restoring again brings it. */
    @Test
    fun theDialogWhenARestoreLeftPhotosOut() {
        val photo = newPhoto()
        seed { newMeal("Khachapuri", photos = listOf(photo)) }
        start(ready = "Khachapuri")
        val backup = writeABackup()
        val inTheWay = testApp.test.services.repository.store.stream(photo.id)
        inTheWay.delete()
        inTheWay.mkdirs()
        File(inTheWay, "other").writeBytes(ByteArray(1))
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(R.string.meals_restored_photos_left_text), substring = true)
        captureWindows("BackupRestoredPhotosLeft")
    }

    @Test
    fun theAnswerForAFileThatIsNoBackup() {
        startInSettings()
        TestDocuments.file("photo.jpg").writeText("not a backup")
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, TestDocuments.uri("photo.jpg"))
        compose.waitForText(words(BackupR.string.backup_refused_not_a_backup_title))
        captureWindows("RestoreNotABackup")
    }

    @Test
    fun theAnswerForABackupOfANewerVersion() {
        startInSettings()
        val backup = writeABackupOf(OtherContent(dataVersion = 2))
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_refused_newer_title, "Meals"))
        captureWindows("RestoreNewerVersion")
    }

    @Test
    fun theAnswerForABackupOfAnotherApp() {
        startInSettings()
        val water = AppName.of("water")
        val backup = writeABackupOf(OtherContent(dataVersion = 1), crypto = keysOfOtherWords(water), appName = water)
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_refused_other_app_title))
        captureWindows("RestoreOtherApp")
    }

    /** The longest words of a restore: the short name of the key comes from fixed words, so it is the same in every run. */
    @Test
    fun theAnswerForABackupMadeWithOtherWords() {
        startInSettings()
        val backup = writeABackupOf(OtherContent(dataVersion = 1), crypto = keysOfOtherWords(MealsServices.APP_NAME))
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_refused_other_key_title))
        captureWindows("RestoreOtherKey")
    }

    /** Meals cannot use its keys once the backup is picked. */
    @Test
    fun theAnswerWhenMealsCannotUseItsKeys() {
        startInSettings()
        val backup = writeABackupOf(OtherContent(dataVersion = 1))
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup) { keyFileCannotBeRead("backup") }
        compose.waitForText(words(BackupR.string.backup_refused_no_keys_title))
        captureWindows("RestoreNoKeys")
    }

    @Test
    fun theAnswerForAFileThatIsCutShort() {
        seedTwoMeals()
        start(ready = "Khachapuri")
        val backup = writeABackup()
        val file = TestDocuments.file(BACKUP_NAME)
        file.writeBytes(file.readBytes().dropLast(1).toByteArray())
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_refused_damaged_title))
        captureWindows("RestoreDamaged")
    }

    @Test
    fun theAnswerForAFileThatCannotBeRead() {
        startInSettings()
        TestDocuments.onOpen = { throw FileNotFoundException("the storage app refuses") }
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT)
        compose.waitForText(words(BackupR.string.backup_not_read_title))
        captureWindows("RestoreNotRead")
    }

    @Test
    fun theAnswerWhenTheBackupCannotBePutAside() {
        seedTwoMeals()
        start(ready = "Khachapuri")
        val backup = writeABackup()
        openSettings()
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        // The staging folder cannot be made: a file stands in its place.
        File(RuntimeEnvironment.getApplication().noBackupFilesDir, "shk-restore").apply {
            deleteRecursively()
            writeText("in the way")
        }
        compose.tap(BackupR.string.backup_restore)
        compose.waitForText(words(BackupR.string.backup_no_room_title))
        captureWindows("RestoreNoRoom")
    }

    @Test
    fun theAnswerForABackupWithSomethingMealsCannotRead() {
        startInSettings()
        val backup = writeABackupOf(OtherContent(dataVersion = 1, listOf(otherRecord("note"))))
        pick(BackupR.string.backup_restore_backup, Intent.ACTION_OPEN_DOCUMENT, backup)
        compose.waitForText(words(BackupR.string.backup_unreadable_title, "Meals"))
        captureWindows("RestoreUnreadable")
    }

    @Test
    fun licences() {
        startInSettings()
        compose.tap(DesignR.string.shk_licences)
        compose.waitForText(words(DesignR.string.shk_licences_intro, "Meals"))
        compose.captureWholeScreen("Licences", config, LIST)
    }

    /** The shortest licence, so that the whole notice fits in a few images. */
    @Test
    fun theNoticeOfOnePartOfLicences() {
        startInSettings()
        compose.tap(DesignR.string.shk_licences)
        compose.tap("BIP-39 English word list")
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
        compose.captureWholeScreen("LicenceNotice", config)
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

    // The damaged file.

    /** The question in place of every screen, while `meals.db` is damaged. */
    @Test
    fun damagedFile() {
        start()
        findDamaged(testApp.test.services.databaseFile)
        compose.waitForText(words(R.string.meals_damaged_title))
        compose.captureWholeScreen("DamagedFile", config)
    }

    @Test
    fun damagedFileStartEmpty() {
        start()
        findDamaged(testApp.test.services.databaseFile)
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.meals_damaged_start_empty))
        captureWindows("DamagedFileStartEmpty")
    }

    /** Settings from its top, with the section "Damaged file". */
    @Test
    fun settingsWithADamagedFile() {
        openSettingsWithADamagedFile()
        captureWindows("SettingsDamagedFile")
    }

    @Test
    fun damagedFileDelete() {
        openSettingsWithADamagedFile()
        compose.tap(SecurityR.string.sec_damaged_delete)
        compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
        captureWindows("DamagedFileDelete")
    }

    /** The question on a phone that lost `meals.db`, but not the stream of a photo. */
    @Test
    fun lostFile() {
        startWithALostFile()
        compose.captureWholeScreen("LostFile", config)
    }

    @Test
    fun lostFileStartEmpty() {
        startWithALostFile()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.meals_lost_start_empty))
        captureWindows("LostFileStartEmpty")
    }

    @Test
    fun lostFileDelete() {
        putLostAside(ApplicationProvider.getApplicationContext(), MealsDatabase.FILE_NAME, MealsServices.PHOTOS_FOLDER, testApp.test.clock.nowMillis - THREE_DAYS)
        start()
        openSettings()
        compose.tap(SecurityR.string.sec_damaged_delete)
        compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
        captureWindows("LostFileDelete")
    }

    /** The question on a phone where only the write-ahead file of `meals.db` is left. */
    @Test
    fun lostFileChanges() {
        startWithOnlyTheLatestChanges()
        compose.captureWholeScreen("LostFileChanges", config)
    }

    @Test
    fun lostFileChangesStartEmpty() {
        startWithOnlyTheLatestChanges()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.meals_lost_changes_start_empty))
        captureWindows("LostFileChangesStartEmpty")
    }

    @Test
    fun lostFileChangesDelete() {
        putChangesAside(ApplicationProvider.getApplicationContext(), MealsDatabase.FILE_NAME, testApp.test.clock.nowMillis - THREE_DAYS)
        start()
        openSettings()
        compose.tap(SecurityR.string.sec_damaged_delete)
        compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
        captureWindows("LostFileChangesDelete")
    }

    /** The question on a phone where nothing of `meals.db` is left. */
    @Test
    fun lostFileNothing() {
        startWithNothingLeft()
        compose.captureWholeScreen("LostFileNothing", config)
    }

    @Test
    fun lostFileNothingStartEmpty() {
        startWithNothingLeft()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.meals_lost_nothing_start_empty))
        captureWindows("LostFileNothingStartEmpty")
    }

    /** The file is lost before Meals makes its objects, as at a start of the app. */
    private fun startWithNothingLeft() {
        loseEverything(ApplicationProvider.getApplicationContext(), MealsDatabase.FILE_NAME)
        start(words(R.string.meals_lost_title))
    }

    /** The write-ahead file is there before Meals makes its objects, as at a start of the app. */
    private fun startWithOnlyTheLatestChanges() {
        loseAllButChanges(ApplicationProvider.getApplicationContext(), MealsDatabase.FILE_NAME)
        start(words(R.string.meals_lost_title))
    }

    /** The stream is there before Meals makes its objects, as at a start of the app. */
    private fun startWithALostFile() {
        loseDatabase(ApplicationProvider.getApplicationContext(), MealsServices.PHOTOS_FOLDER)
        start(words(R.string.meals_lost_title))
    }

    /** Opens Settings on a phone with a damaged file of 2.4 MB, put aside three days before. */
    private fun openSettingsWithADamagedFile() {
        putDamagedAside(ApplicationProvider.getApplicationContext(), MealsDatabase.FILE_NAME, testApp.test.clock.nowMillis - THREE_DAYS, size = 2_400_000)
        start()
        openSettings()
        compose.waitForText(words(SecurityR.string.sec_damaged_delete))
    }

    /** Opens Settings and waits until it shows all of its sections. */
    private fun openSettings() {
        compose.tap(DESTINATION(words(R.string.meals_settings)))
        compose.waitForSettings()
    }

    /** Starts Meals on Today, waits until it shows [ready], and opens Settings. */
    private fun startInSettings(ready: String = words(R.string.meals_no_meals_today)) {
        start(ready)
        openSettings()
    }

    /**
     * Taps the row [row] of Settings and picks [document] in the file
     * picker that Meals opens with [action]. [meanwhile] runs while the
     * picker shows.
     */
    private fun pick(row: Int, action: String, document: Uri = TestDocuments.uri(BACKUP_NAME), meanwhile: () -> Unit = {}) {
        compose.tap(row)
        val shown = checkNotNull(scenario)
        compose.waitForOpened(shown) { it.action == action }
        meanwhile()
        compose.theOpenedScreenCloses(shown, document)
    }

    /** Khachapuri with two photos and soup with one, as the user would have them. */
    private fun seedTwoMeals() {
        val khachapuri = listOf(newPhoto(Color.rgb(200, 120, 40)), newPhoto(Color.rgb(40, 140, 80)))
        val soup = listOf(newPhoto(Color.rgb(200, 60, 40)))
        seed {
            newMeal("Khachapuri", note = "With an egg", photos = khachapuri)
            newMeal("Soup", MealKind.DINNER, day = TODAY.minusDays(1), minute = 19 * 60, photos = soup)
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureWindows(name: String) {
        compose.waitUntilDrawn()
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
        private const val THREE_DAYS = 3 * 86_400_000L

        /** Settings, the part that scrolls and holds Version: not the navigation rail beside it on a tablet, which has a scroll action too. */
        private val SETTINGS
            get() = hasScrollAction() and hasAnyDescendant(hasText(words(R.string.meals_version)))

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
