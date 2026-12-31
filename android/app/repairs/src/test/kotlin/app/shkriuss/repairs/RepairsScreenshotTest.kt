package app.shkriuss.repairs

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.money.Money
import app.shkriuss.core.money.R as MoneyR
import app.shkriuss.core.security.KeysViewModel
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.findDamaged
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.loseEverything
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
import app.shkriuss.feature.repairs.EntryKind
import app.shkriuss.feature.repairs.NextOne
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.data.RepairsDatabase
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.time.LocalDate
import java.util.concurrent.CountDownLatch
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshots of every screen, sheet, dialog and menu of Repairs
 * (docs/apps/repairs/spec.md, "Screens"), also as they show when the
 * database cannot be read or refuses a write, when a photo is not on this
 * phone, is being made or cannot be read, and when the file is damaged or
 * lost, in the four standard configurations: phone light at font scale
 * 1.0, phone dark at 2.0, tablet light at 2.0 and tablet dark at 1.0. Each
 * starts the real activity with the app lock off, on a database written as
 * the user would have, on Thursday 24 December 2026 at noon, with the
 * 24-hour clock of the specification's examples. The dialogs of a backup
 * and a restore are in [BackupScreenshotTest].
 *
 * A screen that scrolls is captured to its end, in parts, and so is the
 * form, a bottom sheet at every width. On the phone an open thing is in
 * place of the things; on the tablet it is beside them. A dialog, a menu
 * or the photo view is captured once. A screenshot with photos waits until
 * they are decoded.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedRepairsApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RepairsScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    private var scenario: ActivityScenario<RepairsActivity>? = null
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** Holds a document that is being read or written, so that what waits for it stays. Opened again at the end of the test. */
    private val held = CountDownLatch(1)

    @Before
    fun thePhone() {
        use24HourClock()
        allowNotifications()
        pickerDocuments()
    }

    @After
    fun closeTheScreen() {
        held.countDown()
        TestDocuments.onOpen = {}
        testApp.test.databaseWork.open()
        scenario?.close()
    }

    // Things.

    @Test
    fun thingsEmpty() {
        start()
        compose.captureWholeScreen("ThingsEmpty", config)
    }

    /** With an overdue next one, one to come, none, no entry, and Other. */
    @Test
    fun things() {
        seedRepairs()
        start(ready = "Car")
        compose.captureWholeScreen("Things", config, LIST)
    }

    @Test
    fun thingsWhenTheDatabaseCannotBeRead() {
        startWithoutTheTable()
        compose.waitForText(words(R.string.repairs_could_not_open))
        compose.captureWholeScreen("ThingsCouldNotOpen", config)
    }

    /** "Repairs may not show notifications yet.", with **Allow**. */
    @Test
    fun thingsWhileAndroidHasNotAsked() {
        allowNotifications(false)
        seedRepairs()
        start(ready = "Car")
        compose.waitForText(words(R.string.repairs_line_not_asked))
        compose.captureWholeScreen("ThingsNotAsked", config, LIST)
    }

    @Test
    fun theQuestionForNotifications() {
        allowNotifications(false)
        seedRepairs()
        start(ready = "Car")
        compose.tap(R.string.repairs_allow)
        compose.waitForText(words(R.string.repairs_question_text))
        captureWindows("NotificationQuestion")
    }

    /** The name is too long, so the dialog says so. */
    @Test
    fun theDialogNewThingWithItsError() {
        start()
        compose.tap(R.string.repairs_new_thing)
        compose.type(R.string.repairs_name, "The old boiler ".repeat(5))
        compose.tap(R.string.repairs_save)
        compose.waitFor(hasError("A name has at most 60 characters."))
        captureWindows("NewThingError")
    }

    // A thing.

    /** Costs in two currencies, so the card has two totals; a long title; photos; a next one of each kind. */
    @Test
    fun aThing() {
        seedRepairs()
        startIn("Car")
        compose.waitForTheWork()
        compose.captureWholeScreen("Thing", config, LIST.takeIf { config.device == ScreenshotConfig.Device.Phone })
    }

    @Test
    fun aThingWithNoEntries() {
        seed { newThing("Bicycle") }
        startIn("Bicycle")
        compose.waitForText(words(R.string.repairs_no_entries_yet))
        compose.captureWholeScreen("ThingEmpty", config)
    }

    /** With no menu, and no cost, so no card. */
    @Test
    fun other() {
        seedRepairs()
        startIn("Other")
        compose.waitFor(rowMatcher("Umbrella, "))
        compose.captureWholeScreen("Other", config)
    }

    @Test
    fun aThingWhenTheDatabaseCannotBeRead() {
        seedRepairs()
        startIn("Car")
        compose.waitFor(rowMatcher("Oil change, "))
        noThingCanBeRead()
        // On a tablet the list says it too, and not in the same moment.
        compose.waitForGone(rowMatcher("Oil change, "))
        compose.waitForGone(rowMatcher("Boiler, "))
        compose.waitForText(words(R.string.repairs_could_not_open))
        compose.captureWholeScreen("ThingCouldNotOpen", config)
    }

    @Test
    fun theMenuOfAThing() {
        seedRepairs()
        startIn("Car")
        compose.waitForTheWork()
        compose.openMenu()
        compose.waitForText(words(R.string.repairs_delete_thing))
        captureWindows("ThingMenu")
    }

    @Test
    fun theDialogRenameThing() {
        seedRepairs()
        startIn("Car")
        compose.waitForTheWork()
        compose.openMenu()
        compose.tap(R.string.repairs_rename)
        compose.waitFor(field(R.string.repairs_name) and hasText("Car"))
        captureWindows("RenameThing")
    }

    /** "This deletes its 4 entries and their 3 photos." */
    @Test
    fun theQuestionOfDeleteThing() {
        seedRepairs()
        askToDeleteTheCar()
        captureWindows("DeleteThing")
    }

    /** "Thing deleted" with **Undo**, over the things. */
    @Test
    fun theSnackbarOfDeleteThing() {
        seedRepairs()
        askToDeleteTheCar()
        compose.tap(R.string.repairs_delete)
        compose.waitForText(words(R.string.repairs_thing_deleted))
        compose.waitFor(rowMatcher("Boiler, "))
        compose.waitForGone(rowMatcher("Car, "))
        captureWindows("ThingDeleted")
    }

    // Next.

    @Test
    fun nextEmpty() {
        start()
        compose.destination(R.string.repairs_next)
        compose.waitForText(words(R.string.repairs_nothing_to_come))
        compose.captureWholeScreen("NextEmpty", config)
    }

    /** Overdue, today, in some days, next year, and one of Other. */
    @Test
    fun next() {
        seedRepairs()
        start(ready = "Car")
        compose.destination(R.string.repairs_next)
        compose.waitForText(words(R.string.repairs_to_come))
        compose.captureWholeScreen("Next", config, LIST)
    }

    @Test
    fun nextWhenTheDatabaseCannotBeRead() {
        startWithoutTheTable()
        compose.destination(R.string.repairs_next)
        compose.waitFor(hasText(words(R.string.repairs_next)) and isHeading())
        compose.waitForText(words(R.string.repairs_could_not_open))
        compose.captureWholeScreen("NextCouldNotOpen", config)
    }

    // The entry form.

    /** Just opened from the car: a repair of today, with nothing typed. */
    @Test
    fun aNewEntry() {
        seed { newThing("Car") }
        startIn("Car")
        compose.openNewEntry()
        compose.captureWholeWindows("NewEntry", config, FORM)
    }

    /** With three photos, a cost, a note and a next one, **Log it** and **Delete**. */
    @Test
    fun anEntryOpenToEdit() {
        val photos = listOf(newPhoto(), newPhoto(Color.rgb(40, 140, 80)), newPhoto(Color.rgb(60, 90, 200)))
        seed {
            newEntry(newThing("Car"), cost = Money(18_000, "GEL"), note = "At Rustam's garage.\nOil 5W-30, 4.5 litres.", next = NEXT_YEAR, photos = photos)
        }
        startInTheForm()
        compose.waitForTheWork()
        compose.captureWholeWindows("EditEntry", config, FORM)
    }

    /** Save with every field wrong that can be: nothing typed, no amount, and a next one that has passed since it was set. */
    @Test
    fun theFormWithItsErrors() {
        seed { newThing("Car") }
        startIn("Car")
        compose.openNewEntry()
        compose.type(R.string.repairs_cost, "12x")
        compose.type(R.string.repairs_note, "a".repeat(2_001))
        compose.tap(R.string.repairs_add_next_one)
        compose.waitFor(hasContentDescription(words(R.string.repairs_remove_next_one)))
        testApp.test.clock.advanceBy(366 * 86_400_000L)
        compose.tap(R.string.repairs_save)
        compose.waitForText(words(R.string.repairs_time_has_passed))
        compose.waitFor(hasError(words(R.string.repairs_title_missing)))
        compose.waitFor(hasError("A note has at most 2,000 characters."))
        // The long note would fill eight images, and its words stand under it.
        compose.type(R.string.repairs_note, "")
        compose.waitForGone(hasError("A note has at most 2,000 characters."))
        compose.captureWholeWindows("EntryErrors", config, FORM)
    }

    @Test
    fun theFormWhenTheDatabaseRefuses() {
        seed { newThing("Car") }
        startIn("Car")
        compose.openNewEntry()
        compose.type(R.string.repairs_what_was_done, "Oil change")
        refuseWritesTo("entry")
        compose.tap(R.string.repairs_save)
        compose.waitForText(words(R.string.repairs_entry_not_saved))
        compose.captureWholeWindows("EntryNotSaved", config, FORM)
    }

    /** "Could not open your repairs." on top, and the form keeps what it holds. */
    @Test
    fun theFormWhenTheDatabaseCannotBeRead() {
        seed { newEntry(newThing("Car")) }
        startInTheForm()
        noThingCanBeRead()
        compose.waitFor(hasText(words(R.string.repairs_could_not_open)) and hasAnyAncestor(hasAnyDescendant(hasText(words(R.string.repairs_save)))))
        // The screen behind it says it too, and not in the same moment.
        compose.waitForGone(rowMatcher("Oil change, "))
        compose.waitForGone(rowMatcher("Car, "))
        compose.captureWholeWindows("EntryCouldNotOpen", config, FORM)
    }

    /** A square with a progress circle, "Adding a photo", and the buttons for photos and **Save** off. */
    @Test
    fun theFormWhileAPhotoIsMade() {
        seed { newThing("Car") }
        startIn("Car")
        compose.openNewEntry()
        // The storage does not answer, so the photo stays in the making.
        TestDocuments.onOpen = { held.await() }
        pick("plate.jpg", plate(Color.RED))
        compose.waitForText(words(R.string.repairs_adding_photo))
        compose.captureWholeWindows("EntryMakingPhoto", config, FORM)
    }

    /** Android stopped Repairs while the form held a new photo: the form comes back without it, and says so. */
    @Test
    fun theFormWhoseNewPhotosWereNotKept() {
        seed { newThing("Car") }
        compose.afterAStopWithANewPhotoInTheForm("Car") {
            compose.waitForText(words(R.string.repairs_photos_lost))
            compose.captureWholeWindows("EntryPhotosLost", config, FORM)
        }
    }

    @Test
    fun theFormWithAPhotoNotOnThisPhone() {
        val gone = newPhoto(Color.BLUE)
        seed { newEntry(newThing("Car"), photos = listOf(newPhoto(), gone)) }
        removeTheStreamOf(gone.id)
        startInTheForm()
        compose.waitFor(readsAs("${photoName(2, 2)}, ${words(R.string.repairs_not_on_phone)}"))
        compose.waitForTheWork()
        compose.captureWholeWindows("EntryNotOnPhone", config, FORM)
    }

    /** A picked document that is no photo: the snackbar says so on the sheet, over the form. */
    @Test
    fun theSnackbarOnTheSheet() {
        seed { newThing("Car") }
        startIn("Car")
        compose.openNewEntry()
        pick("notes.jpg", "Not a photo".toByteArray())
        compose.waitForText(words(R.string.repairs_cannot_decode))
        compose.waitForTheWork()
        captureWindows("EntrySnackbar")
    }

    /** The question over the screen, with the sheet gone. */
    @Test
    fun theQuestionToDiscardChanges() {
        seed { newThing("Car") }
        startIn("Car")
        compose.openNewEntry()
        compose.type(R.string.repairs_what_was_done, "Oil change")
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.repairs_discard_question))
        captureWindows("DiscardQuestion")
    }

    @Test
    fun theDialogThingOfTheForm() {
        seedRepairs()
        startIn("Car")
        compose.waitForTheWork()
        compose.openEntry("Oil change")
        compose.tap(rowMatcher("${words(R.string.repairs_thing)}, "))
        compose.waitFor(hasText("Bicycle") and SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected))
        captureWindows("ThingOfEntry")
    }

    /** On a day of November 2026, which is over: Material's picker marks the real today in the month it shows. */
    @Test
    fun theDatePicker() {
        seed { newEntry(newThing("Car"), day = LocalDate.of(2026, 11, 12)) }
        startInTheForm()
        compose.tap(rowMatcher("${words(R.string.repairs_date)}, "))
        compose.waitFor(hasText(words(DesignR.string.shk_ok)) and hasClickAction())
        captureWindows("DatePicker")
    }

    /** The next one is due today, and the time typed has passed. */
    @Test
    fun theTimePickerRefusesATimeThatHasPassed() {
        seed { newEntry(newThing("Car"), next = NextOne(TODAY, 18 * 60)) }
        startInTheForm()
        compose.tap(rowMatcher("${words(R.string.repairs_next_time_spoken)}, "))
        compose.waitFor(field(DesignR.string.shk_hour))
        compose.onNode(field(DesignR.string.shk_hour)).performTextReplacement("8")
        compose.tap(DesignR.string.shk_ok)
        compose.waitForText(words(R.string.repairs_time_has_passed))
        captureWindows("TimePickerRefuses")
    }

    @Test
    fun theCurrencyDialog() {
        seedRepairs()
        startIn("Car")
        compose.waitForTheWork()
        compose.openEntry("Oil change")
        compose.tap(rowMatcher("${words(R.string.repairs_currency)}, "))
        compose.waitFor(hasText(words(MoneyR.string.money_in_use)) and isHeading())
        captureWindows("Currency")
    }

    // The photo view.

    @Test
    fun thePhotoView() {
        openThePhotoView()
        captureWindows("PhotoView")
    }

    @Test
    fun theMenuOfThePhotoView() {
        openThePhotoView()
        compose.openMenu()
        compose.waitForText(words(R.string.repairs_save_copy))
        captureWindows("PhotoViewMenu")
    }

    /** The words in the place of the photo, and no menu. */
    @Test
    fun thePhotoViewOfAPhotoNotOnThisPhone() {
        val gone = newPhoto()
        seed { newEntry(newThing("Car"), photos = listOf(gone)) }
        removeTheStreamOf(gone.id)
        startInTheForm()
        compose.tap(readsAs("${photoName(1, 1)}, ${words(R.string.repairs_not_on_phone)}"))
        compose.waitFor(hasText(photoName(1, 1)) and isHeading())
        compose.waitForText(words(R.string.repairs_not_on_phone))
        captureWindows("PhotoViewNotOnPhone")
    }

    /** The storage fails the read of the photo: the words say nothing of the photo itself, and **Try again** reads it again. */
    @Test
    fun thePhotoViewWhenThePhotoCannotBeRead() {
        seed { newEntry(newThing("Car"), photos = listOf(newPhoto())) }
        startInTheForm()
        compose.waitFor(photoOf(1, 1))
        compose.waitForTheWork()
        testApp.test.photosCannotBeRead = true
        compose.tap(photoOf(1, 1))
        compose.waitForText(words(R.string.repairs_photo_not_opened))
        compose.waitForTheWork()
        captureWindows("PhotoViewNotOpened")
    }

    /** "Saving a copy" while the place chosen takes the copy. */
    @Test
    fun theProgressDialogOfSaveACopy() {
        openThePhotoView()
        compose.openMenu()
        compose.tap(R.string.repairs_save_copy)
        val shown = checkNotNull(scenario)
        compose.waitForOpened(shown) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        TestDocuments.onOpen = { held.await() }
        compose.theOpenedScreenCloses(shown, document("copy.jpg"))
        compose.waitForText(words(R.string.repairs_saving_copy))
        captureWindows("SavingCopy")
    }

    // Settings.

    @Test
    fun settingsWithoutPhotos() {
        openSettings()
        compose.waitForText(words(R.string.repairs_no_photos))
        compose.captureWholeScreen("SettingsNoPhotos", config, SETTINGS)
    }

    /** "3 photos, 40 kB of 2 GB" and what follows. */
    @Test
    fun settings() {
        seedRepairs()
        openSettings(ready = "Car")
        compose.waitForText("3 photos, ", substring = true)
        compose.captureWholeScreen("Settings", config, SETTINGS)
    }

    /** Before the recovery key is set up. */
    @Test
    @Config(application = NewRepairsApp::class)
    fun settingsWithNoRecoveryKey() {
        openSettings()
        compose.captureWholeScreen("SettingsNoRecoveryKey", config, SETTINGS)
    }

    @Test
    @Config(application = StoppedSetupRepairsApp::class)
    fun settingsAfterASetupThatStopped() {
        openSettings()
        compose.captureWholeScreen("SettingsSetupNotFinished", config, SETTINGS)
    }

    /** While Android cannot read the key file that says whether Repairs has its keys. */
    @Test
    fun settingsWhenTheRecoveryKeyCannotBeRead() {
        keyFileCannotBeRead("record")
        openSettings()
        compose.waitFor(hasContentDescription("Recovery key, Could not be read now"))
        compose.captureWholeScreen("SettingsKeyNotRead", config, SETTINGS)
    }

    /**
     * While nobody can tell whether the app lock is on. The first bytes of
     * the file that says so are cut off while Settings shows, and Settings
     * reads the keys again, as on the way back from a screen of the
     * recovery key. Leaving Repairs would lock it.
     */
    @Test
    fun settingsWhenTheAppLockCannotBeRead() {
        openSettings()
        val fileKey = File(context.filesDir, "shk-keys/file-key")
        fileKey.writeBytes(fileKey.readBytes().copyOf(4))
        checkNotNull(scenario).onActivity { ViewModelProvider(it)[KeysViewModel::class.java].refresh() }
        compose.waitFor(hasContentDescription("App lock, Needs repair"))
        compose.captureWholeScreen("SettingsAppLockNeedsRepair", config, SETTINGS)
    }

    /** With the owner's sentence about a recovery key made in another app. */
    @Test
    @Config(application = NewRepairsApp::class)
    fun theDialogWhenTheRecoveryKeyIsFirstNeededForTheAppLock() {
        openSettings()
        compose.tap(SecurityR.string.sec_settings_app_lock)
        compose.waitForText(words(SecurityR.string.sec_first_need_set_up_title))
        captureWindows("FirstNeedAppLock")
    }

    @Test
    fun licences() {
        start()
        compose.openLicences()
        compose.captureWholeScreen("Licences", config, LIST)
    }

    /** The shortest licence, so that the whole notice fits in a few images. */
    @Test
    fun theNoticeOfOnePartOfLicences() {
        start()
        compose.openLicences()
        compose.tap("BIP-39 English word list")
        compose.waitForText("Copyright (c) 2013-2016 Pavol Rusnak", substring = true)
        compose.captureWholeScreen("LicenceNotice", config)
    }

    @Test
    fun settingsWhenTheDatabaseCannotBeRead() {
        startWithoutTheTable()
        compose.openSettings()
        compose.waitForText(words(R.string.repairs_could_not_open))
        compose.captureWholeScreen("SettingsCouldNotOpen", config, SETTINGS)
    }

    // The damaged file.

    /** The question in place of every screen, while `repairs.db` is damaged. */
    @Test
    fun damagedFile() {
        start()
        findDamaged(testApp.repairs.databaseFile)
        compose.waitForText(words(R.string.repairs_damaged_title))
        compose.captureWholeScreen("DamagedFile", config)
    }

    @Test
    fun damagedFileStartEmpty() {
        start()
        findDamaged(testApp.repairs.databaseFile)
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.repairs_damaged_start_empty))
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
        askToDeleteTheFile()
        captureWindows("DamagedFileDelete")
    }

    /** The question while `repairs.db` is gone and the photos are still there. */
    @Test
    fun lostFile() {
        startWithLostRepairs()
        compose.captureWholeScreen("LostFile", config)
    }

    @Test
    fun lostFileStartEmpty() {
        startWithLostRepairs()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.repairs_lost_start_empty))
        captureWindows("LostFileStartEmpty")
    }

    @Test
    fun lostFileDelete() {
        putLostAside(context, RepairsDatabase.FILE_NAME, RepairsDatabase.PHOTOS_FOLDER, threeDaysAgo())
        openSettings()
        askToDeleteTheFile()
        captureWindows("LostFileDelete")
    }

    /** The question while only the write-ahead file of `repairs.db` is left. */
    @Test
    fun lostFileChanges() {
        startWithOnlyTheLatestChanges()
        compose.captureWholeScreen("LostFileChanges", config)
    }

    @Test
    fun lostFileChangesStartEmpty() {
        startWithOnlyTheLatestChanges()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.repairs_lost_changes_start_empty))
        captureWindows("LostFileChangesStartEmpty")
    }

    @Test
    fun lostFileChangesDelete() {
        putChangesAside(context, RepairsDatabase.FILE_NAME, threeDaysAgo())
        openSettings()
        askToDeleteTheFile()
        captureWindows("LostFileChangesDelete")
    }

    /** The question while nothing of `repairs.db` is left. */
    @Test
    fun lostFileNothing() {
        startWithNothingLeft()
        compose.captureWholeScreen("LostFileNothing", config)
    }

    @Test
    fun lostFileNothingStartEmpty() {
        startWithNothingLeft()
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(R.string.repairs_lost_nothing_start_empty))
        captureWindows("LostFileNothingStartEmpty")
    }

    /** Captures every window: a sheet, dialog or menu over the screen. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun captureWindows(name: String) {
        compose.waitUntilDrawn()
        captureScreenRoboImage("src/test/screenshots/${name}_${config.name}.png")
    }

    /** Starts Repairs, and waits until Things shows [ready]. */
    private fun start(ready: String = words(R.string.repairs_no_things)) {
        scenario = ActivityScenario.launch(RepairsActivity::class.java)
        compose.waitForText(ready)
    }

    /** Starts Repairs and opens [thing], or Other. */
    private fun startIn(thing: String) {
        start(ready = thing)
        compose.openThing(thing)
    }

    /** Starts Repairs, and opens the form of the car's oil change. */
    private fun startInTheForm() {
        startIn("Car")
        compose.openEntry("Oil change")
        compose.waitFor(field(R.string.repairs_what_was_done) and hasText("Oil change"))
    }

    /** Starts Repairs with a table gone, so that every read fails, and lets the first frame come before the first read. */
    private fun startWithoutTheTable() {
        sql("DROP TABLE photo", "DROP TABLE entry")
        testApp.test.databaseWork.close()
        // The title of the list.
        start(ready = words(R.string.repairs_things))
        testApp.test.databaseWork.open()
    }

    /** Every read of the things fails from now on, and each screen reads them again. */
    private fun noThingCanBeRead() = sql("ALTER TABLE thing RENAME TO thing_away", "UPDATE thing_away SET id = id")

    private fun startWithLostRepairs() {
        // The photo is there and the file is not before Repairs makes its objects, as at a start of the app.
        loseDatabase(context, RepairsDatabase.PHOTOS_FOLDER)
        start(words(R.string.repairs_lost_title))
    }

    private fun startWithOnlyTheLatestChanges() {
        loseAllButChanges(context, RepairsDatabase.FILE_NAME)
        start(words(R.string.repairs_lost_title))
    }

    private fun startWithNothingLeft() {
        loseEverything(context, RepairsDatabase.FILE_NAME)
        start(words(R.string.repairs_lost_title))
    }

    private fun openSettings(ready: String = words(R.string.repairs_no_things)) {
        start(ready)
        compose.openSettings()
    }

    /** Opens Settings on a phone with a damaged file of 2.4 MB, put aside three days before. */
    private fun openSettingsWithADamagedFile() {
        putDamagedAside(context, RepairsDatabase.FILE_NAME, threeDaysAgo(), size = 2_400_000)
        openSettings()
        compose.waitForText(words(SecurityR.string.sec_damaged_delete))
    }

    private fun askToDeleteTheFile() {
        compose.tap(SecurityR.string.sec_damaged_delete)
        compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
    }

    private fun threeDaysAgo(): Long = testApp.test.clock.nowMillis - 3 * 86_400_000L

    private fun askToDeleteTheCar() {
        startIn("Car")
        compose.waitForTheWork()
        compose.openMenu()
        compose.tap(R.string.repairs_delete_thing)
        compose.waitForText("Delete the thing Car?")
    }

    /** Picks the document [name], holding [bytes], in the open form. */
    private fun pick(name: String, bytes: ByteArray) {
        compose.tap(R.string.repairs_choose_photos)
        val shown = checkNotNull(scenario)
        compose.waitForOpened(shown) { it.action == MediaStore.ACTION_PICK_IMAGES }
        compose.theOpenedScreenCloses(shown, pickedAnswer(document(name, bytes)))
    }

    /** Opens the second photo of the car's oil change, and waits until it is decoded. */
    private fun openThePhotoView() {
        seed { newEntry(newThing("Car"), photos = listOf(newPhoto(), newPhoto(Color.rgb(40, 140, 80)))) }
        startInTheForm()
        compose.tap(photoOf(2, 2))
        compose.waitFor(hasContentDescription(photoName(2, 2)) and hasZoomActions)
        compose.waitForTheWork()
    }

    private fun removeTheStreamOf(id: String) = check(testApp.repairs.repository.files.store.stream(id).delete())

    /**
     * Car: an oil change that is overdue, with a photo and a cost; a clutch
     * with a long title, two photos and a cost in euros; an inspection due
     * next year, and tyres. Boiler: serviced last year, due today at 18:00.
     * Washing machine: due in a week. Bicycle: no entry. Other: an umbrella,
     * and a passport due in March.
     */
    private fun seedRepairs() = seed {
        val car = newThing("Car")
        newEntry(car, title = "Tyres", day = LocalDate.of(2025, 11, 4), kind = EntryKind.SERVICE, cost = Money(6_000, "GEL"))
        newEntry(car, title = "Inspection", day = LocalDate.of(2026, 10, 2), cost = Money(10_050, "GEL"), next = NextOne(LocalDate.of(2027, 10, 2), 600))
        newEntry(
            car,
            title = "New clutch, with the flywheel and the release bearing, after the noise in third gear",
            kind = EntryKind.REPAIR,
            day = LocalDate.of(2026, 11, 20),
            cost = Money(74_000, "EUR"),
            photos = listOf(newPhoto(Color.rgb(40, 140, 80)), newPhoto(Color.rgb(60, 90, 200))),
        )
        newEntry(car, cost = Money(18_000, "GEL"), next = NextOne(LocalDate.of(2026, 12, 12), 540), photos = listOf(newPhoto()))
        val boiler = newThing("Boiler")
        newEntry(boiler, title = "Yearly service", day = LocalDate.of(2025, 12, 23), next = NextOne(TODAY, 18 * 60))
        newEntry(newThing("Washing machine"), title = "Clean the filter", day = LocalDate.of(2026, 9, 1), next = NextOne(TODAY.plusDays(7), 540))
        newThing("Bicycle")
        newEntry(title = "Umbrella", kind = EntryKind.REPAIR, day = LocalDate.of(2026, 10, 18))
        newEntry(title = "New passport photo", day = LocalDate.of(2026, 3, 9), next = NextOne(LocalDate.of(2027, 3, 9), 540))
    }

    companion object {
        /** Settings, the part that scrolls and holds Version: not the navigation rail beside it on a tablet, which has a scroll action too. */
        private val SETTINGS
            get() = hasScrollAction() and hasAnyDescendant(hasText(words(R.string.repairs_version)))

        /** The form, in its sheet: the part that scrolls and holds Save. */
        private val FORM
            get() = hasScrollAction() and hasAnyDescendant(hasText(words(R.string.repairs_save)))

        /** A list of rows, not the navigation rail beside it on a tablet, which has a scroll action too. */
        private val LIST = hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo)

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
