package app.shkriuss.shelf

import android.app.Application
import android.content.Intent
import android.graphics.Color
import android.provider.MediaStore
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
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
import app.shkriuss.feature.shelf.ItemFormViewModel
import app.shkriuss.feature.shelf.ItemsViewModel
import app.shkriuss.feature.shelf.R
import app.shkriuss.feature.shelf.data.ItemEntity
import app.shkriuss.feature.shelf.data.PhotoEntity
import app.shkriuss.feature.shelf.data.PlaceEntity
import app.shkriuss.feature.shelf.data.ShelfDatabase
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.util.concurrent.CountDownLatch
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshots of every screen, sheet, dialog and menu of Shelf in the four
 * standard configurations (docs/apps/shelf/spec.md, "Screens"), but for the
 * dialogs of a backup and a restore ([BackupScreenshotTest]).
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedShelfApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShelfScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    private var scenario: ActivityScenario<ShelfActivity>? = null

    /** Holds a document that is being read or written, so that what waits for it stays. Opened again at the end of the test. */
    private val held = CountDownLatch(1)

    @After
    fun closeTheScreen() {
        held.countDown()
        TestDocuments.onOpen = {}
        scenario?.close()
    }

    // Items.

    @Test
    fun itemsEmpty() {
        start()
        compose.captureWholeScreen("ItemsEmpty", config)
    }

    /** By name: with a photo or without, with the longest name and spot, in a place or in none, one piece or many. */
    @Test
    fun items() {
        seedShelf()
        start(ready = "Drill")
        compose.captureWholeScreen("Items", config, LIST)
    }

    /** What Items says when the database cannot be read. */
    @Test
    fun itemsWhenTheDatabaseCannotBeRead() {
        seed { newItem("Drill") }
        start(ready = "Drill")
        refuseReadsOf(ItemEntity.TABLE)
        compose.waitForText(words(R.string.shelf_could_not_open))
        compose.captureWholeScreen("ItemsCouldNotOpen", config)
    }

    /** One found by its name, and one by its note, which says so. */
    @Test
    fun aSearch() {
        seedShelf()
        start(ready = "Drill")
        search("drill")
        compose.waitForGone(rowMatcher("Lamp, "))
        compose.captureWholeScreen("Search", config, LIST)
    }

    @Test
    fun aSearchWithNoMatch() {
        seedShelf()
        start(ready = "Drill")
        search("saw")
        compose.waitForText("No items match “saw”.")
        compose.captureWholeScreen("SearchNoMatch", config)
    }

    // Places.

    @Test
    fun placesEmpty() {
        start()
        openPlaces()
        compose.waitForText(words(R.string.shelf_no_places_yet))
        compose.captureWholeScreen("PlacesEmpty", config)
    }

    /** By name, one with the longest name and one with no items, then No place. */
    @Test
    fun places() {
        seedShelf()
        start(ready = "Drill")
        openPlaces()
        compose.waitFor(rowMatcher("No place, "))
        compose.captureWholeScreen("Places", config, LIST)
    }

    @Test
    fun placesWhenTheDatabaseCannotBeRead() {
        seedShelf()
        start(ready = "Drill")
        openPlaces()
        compose.waitFor(rowMatcher("No place, "))
        refuseReadsOf(PlaceEntity.TABLE)
        compose.waitForText(words(R.string.shelf_could_not_open))
        compose.captureWholeScreen("PlacesCouldNotOpen", config)
    }

    /** An open place: its rows leave out the place, and the lamp, with neither spot nor number, has no second line. */
    @Test
    fun aPlace() {
        seedShelf()
        start(ready = "Drill")
        openThePlace("Storage room", itsItem = "Folding chair, ")
        compose.captureWholeScreen("Place", config, LIST.takeIf { config.device == ScreenshotConfig.Device.Phone })
    }

    @Test
    fun aPlaceWithNoItems() {
        seedShelf()
        start(ready = "Drill")
        compose.openPlace("Garage")
        compose.waitForText(words(R.string.shelf_no_items_here))
        compose.captureWholeScreen("PlaceEmpty", config)
    }

    /** No place, which has no menu. */
    @Test
    fun noPlace() {
        seedShelf()
        start(ready = "Drill")
        openThePlace("No place", itsItem = "Drill")
        compose.captureWholeScreen("NoPlace", config, LIST.takeIf { config.device == ScreenshotConfig.Device.Phone })
    }

    /** An open place whose database cannot be read keeps its name in the top bar. */
    @Test
    fun aPlaceWhenTheDatabaseCannotBeRead() {
        seedShelf()
        start(ready = "Drill")
        openThePlace("Storage room", itsItem = "Folding chair, ")
        refuseReadsOf(ItemEntity.TABLE)
        compose.waitForText(words(R.string.shelf_could_not_open))
        compose.waitForGone(rowMatcher("Folding chair, "))
        compose.captureWholeScreen("PlaceCouldNotOpen", config)
    }

    /** The menu of a place: Rename and Delete place. */
    @Test
    fun theMenuOfAPlace() {
        seedShelf()
        start(ready = "Drill")
        openThePlace("Storage room", itsItem = "Folding chair, ")
        compose.openMenu()
        compose.waitForText(words(R.string.shelf_delete_place))
        captureWindows("PlaceMenu")
    }

    /** "Its 3 items stay, under No place." */
    @Test
    fun theQuestionOfDeletePlace() {
        seedShelf()
        start(ready = "Drill")
        openThePlace("Storage room", itsItem = "Folding chair, ")
        compose.openMenu()
        compose.tap(R.string.shelf_delete_place)
        compose.waitForText("Its 3 items stay, under No place.")
        captureWindows("DeletePlace")
    }

    // The place dialog.

    @Test
    fun theDialogOfANewPlace() {
        openTheDialogOfANewPlace()
        captureWindows("NewPlace")
    }

    /** A name that is too long says why under the field. */
    @Test
    fun theDialogOfAPlaceWithItsError() {
        openTheDialogOfANewPlace()
        compose.onNode(PLACE_NAME).performTextReplacement("Storage room ".repeat(6))
        compose.tap(inTheDialog(R.string.shelf_save))
        compose.waitFor(hasError("A name has at most 60 characters."))
        captureWindows("NewPlaceError")
    }

    @Test
    fun renameOfAPlace() {
        seedShelf()
        start(ready = "Drill")
        openThePlace("Storage room", itsItem = "Folding chair, ")
        compose.openMenu()
        compose.tap(R.string.shelf_rename)
        compose.waitFor(PLACE_NAME)
        captureWindows("RenamePlace")
    }

    // The item form.

    /** A new item from Items: in No place, one piece, with no photo yet. */
    @Test
    fun aNewItem() {
        start()
        compose.openNewItem()
        compose.captureWholeWindows("NewItem", config, FORM)
    }

    /** An item open to edit: a place, a spot, three photos and a note, with Delete. */
    @Test
    fun anItemOpenToEdit() {
        seed { newChair(photos = threePhotos(), note = "Lent to Nino until spring. She has the cover too.") }
        start(ready = "Folding chair")
        openTheForm()
        compose.captureWholeWindows("EditItem", config, FORM)
    }

    /** Save with every field wrong: each says why. */
    @Test
    fun theFormWithItsErrors() {
        start()
        compose.openNewItem()
        compose.type(R.string.shelf_name, "Folding chair ".repeat(8))
        compose.type(R.string.shelf_spot, "Box 3, top shelf ".repeat(7))
        compose.type(R.string.shelf_how_many, "10000")
        compose.type(R.string.shelf_note, "A long note about the chairs. ".repeat(34))
        compose.tap(R.string.shelf_save)
        compose.waitFor(hasError("A note has at most 1,000 characters."))
        compose.captureWholeWindows("FormErrors", config, FORM)
    }

    /** Android stopped Shelf while the form held a new photo: the form comes back without it, and says so. */
    @Test
    fun theFormWhoseNewPhotosWereNotKept() {
        compose.stoppedWithANewPhotoInTheForm {
            compose.waitForText(words(R.string.shelf_photos_lost))
            compose.captureWholeWindows("FormPhotosLost", config, FORM)
        }
    }

    /** A Save the database refuses: "Could not save the item. Try again." above the buttons, and the form stays with what was typed. */
    @Test
    fun theFormWhenTheDatabaseRefuses() {
        start()
        refuseWritesTo(ItemEntity.TABLE)
        compose.openNewItem()
        // As typing would, but with no field focused: the write takes real time, and a blinking cursor would show or not by chance.
        model<ItemFormViewModel>().onNameChange("Folding chair")
        compose.tap(R.string.shelf_save)
        compose.waitForText(words(R.string.shelf_item_not_saved))
        compose.captureWholeWindows("FormNotSaved", config, FORM)
    }

    /** The form while the database cannot be read: "Could not open your items.", and the form keeps what it holds. */
    @Test
    fun theFormWhenTheDatabaseCannotBeRead() {
        seed { newChair(photos = listOf(newPhoto())) }
        start(ready = "Folding chair")
        openTheForm()
        refuseReadsOf(PhotoEntity.TABLE)
        compose.waitFor(hasText(words(R.string.shelf_could_not_open)) and hasAnyAncestor(FORM))
        compose.captureWholeWindows("FormCouldNotOpen", config, FORM)
    }

    /** A photo whose stream is not on this phone, as after a restore that could not move it in: "Not on this phone" under it. */
    @Test
    fun theFormWithAPhotoNotOnThisPhone() {
        val gone = newPhoto(Color.BLUE)
        seed { newChair(photos = listOf(newPhoto(), gone)) }
        removeTheStreamOf(gone.id)
        start(ready = "Folding chair")
        openTheForm()
        // The words under the square are read with it, as one item.
        compose.waitFor(readsAs("Photo 2 of 2, ${words(R.string.shelf_not_on_phone)}"))
        compose.captureWholeWindows("FormNotOnPhone", config, FORM)
    }

    /** A photo being made from the picker: a square with a progress circle, "Adding a photo", and Take a photo, Choose photos and Save off. */
    @Test
    fun theFormWhileAPhotoIsMade() {
        start()
        compose.openNewItem()
        // The storage does not answer, so the photo stays in the making.
        pick("chair.jpg", chair(Color.RED)) { TestDocuments.onOpen = { held.await() } }
        compose.waitFor(hasContentDescription(words(R.string.shelf_adding_photo)) or hasText(words(R.string.shelf_adding_photo)))
        compose.captureWholeWindows("FormMakingPhoto", config, FORM, workEnds = false)
    }

    /** A picked document that is no photo: the snackbar says so on the sheet, over the form. */
    @Test
    fun theSnackbarOnTheSheet() {
        start()
        compose.openNewItem()
        pick("notes.jpg", "Not a photo".toByteArray())
        compose.waitForText(words(R.string.shelf_cannot_decode))
        captureWindows("FormSnackbar")
    }

    /** The dialog "Place" with more places than fit, open at the one that is chosen. */
    @Test
    fun theDialogPlaceOfTheForm() {
        seed {
            repeat(40) { newPlace("Box ${it + 10}") }
            newItem("Lamp", newPlace("Storage room"))
        }
        start(ready = "Lamp")
        compose.openItem("Lamp, ")
        compose.tap(rowMatcher("${words(R.string.shelf_place)}, "))
        compose.waitFor(inTheChooser("Storage room"))
        captureWindows("ChoosePlace")
    }

    /** With no place yet: No place, and New place. */
    @Test
    fun theDialogPlaceWithNoPlaceYet() {
        start()
        compose.openNewItem()
        compose.openTheChooser()
        captureWindows("ChoosePlaceEmpty")
    }

    /** "Discard your changes?" after a swipe down of a changed form. */
    @Test
    fun theQuestionBeforeAChangedFormCloses() {
        start()
        compose.openNewItem()
        compose.type(R.string.shelf_name, "Folding chair")
        compose.swipeTheSheetDown()
        compose.waitForText(words(R.string.shelf_discard_question))
        captureWindows("DiscardQuestion")
    }

    // The photo view.

    @Test
    fun thePhotoView() {
        openThePhotoView()
        compose.waitFor(hasContentDescription("Photo 2 of 3") and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
        captureWindows("PhotoView")
    }

    /** The menu of the photo view: Save a copy. */
    @Test
    fun theMenuOfThePhotoView() {
        openThePhotoView()
        compose.waitForTheWork()
        compose.openMenu()
        compose.waitForText(words(R.string.shelf_save_copy))
        captureWindows("PhotoViewMenu")
    }

    /** A photo that is not on this phone, open in the photo view: the words in its place, and no menu. */
    @Test
    fun thePhotoViewOfAPhotoNotOnThisPhone() {
        val gone = newPhoto(Color.BLUE)
        seed { newChair(photos = listOf(gone)) }
        removeTheStreamOf(gone.id)
        start(ready = "Folding chair")
        openTheForm()
        compose.tap(readsAs("Photo 1 of 1, ${words(R.string.shelf_not_on_phone)}"))
        compose.waitFor(title("Photo 1 of 1"))
        compose.waitForText(words(R.string.shelf_not_on_phone))
        captureWindows("PhotoViewNotOnPhone")
    }

    /** The storage fails the read of the photo: the words say nothing of the photo itself, and Try again reads it again. */
    @Test
    fun thePhotoViewWhenThePhotoCannotBeRead() {
        seed { newChair(photos = listOf(newPhoto())) }
        start(ready = "Folding chair")
        openTheForm()
        testApp.test.photosCannotBeRead = true
        compose.openPhoto(1, count = 1)
        compose.waitForText(words(R.string.shelf_photo_not_opened))
        captureWindows("PhotoViewNotOpened")
    }

    /** The database fails while a photo is open in the photo view: "Could not open your items." */
    @Test
    fun thePhotoViewWhenTheDatabaseCannotBeRead() {
        openThePhotoView()
        compose.waitForTheWork()
        refuseThePhotosKeys()
        compose.waitForText(words(R.string.shelf_could_not_open))
        captureWindows("PhotoViewCouldNotOpen")
    }

    /** "Saving a copy" while the place chosen takes the copy. */
    @Test
    fun theProgressDialogOfSaveACopy() {
        openThePhotoView()
        compose.waitForTheWork()
        compose.openMenu()
        compose.tap(R.string.shelf_save_copy)
        val shown = checkNotNull(scenario)
        compose.waitForOpened(shown) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        // The storage does not answer, so "Saving a copy" stays on screen.
        TestDocuments.onOpen = { held.await() }
        compose.theOpenedScreenCloses(shown, document("copy.jpg"))
        compose.waitForText(words(R.string.shelf_saving_copy))
        captureWindows("SavingCopy", workEnds = false)
    }

    // Snackbars.

    /** Items right after Delete, with "Item deleted" and Undo at the bottom. */
    @Test
    fun theSnackbarOfDelete() {
        seedShelf()
        start(ready = "Drill")
        compose.openItem("Drill, ")
        compose.waitForTheWork()
        compose.tap(R.string.shelf_delete)
        compose.waitForText(words(R.string.shelf_item_deleted))
        compose.waitForGone(rowMatcher("Drill, "))
        captureWindows("ItemDeleted")
    }

    /** Places right after Delete place: the place closed, its items are in No place, and Undo shows. */
    @Test
    fun theSnackbarOfDeletePlace() {
        seedShelf()
        start(ready = "Drill")
        openThePlace("Storage room", itsItem = "Folding chair, ")
        compose.openMenu()
        compose.tap(R.string.shelf_delete_place)
        compose.tap(inTheDialog(R.string.shelf_delete))
        compose.waitForText(words(R.string.shelf_place_deleted))
        compose.waitFor(readsAs("No place, 4 items"))
        captureWindows("PlaceDeleted")
    }

    // Settings.

    /** Settings with three photos: their count and size, of the 2 GB that Shelf keeps. */
    @Test
    fun settings() {
        seed { newChair(photos = threePhotos()) }
        start(ready = "Folding chair")
        openSettings(shows = " of 2 GB")
        compose.captureWholeScreen("Settings", config, SETTINGS)
    }

    @Test
    fun settingsWithNoPhotos() {
        start()
        openSettings(shows = words(R.string.shelf_no_photos))
        compose.captureWholeScreen("SettingsNoPhotos", config, SETTINGS)
    }

    /** The photos cannot be counted: the words in their section, and About stays. */
    @Test
    fun settingsWhenTheDatabaseCannotBeRead() {
        seed { newChair(photos = listOf(newPhoto())) }
        start(ready = "Folding chair")
        openSettings(shows = " of 2 GB")
        refuseReadsOf(PhotoEntity.TABLE)
        compose.waitForText(words(R.string.shelf_could_not_open))
        compose.captureWholeScreen("SettingsCouldNotOpen", config, SETTINGS)
    }

    /** Before the recovery key is set up. */
    @Test
    @Config(application = NewShelfApp::class)
    fun settingsWithNoRecoveryKey() {
        start()
        openSettings(shows = words(R.string.shelf_no_photos))
        compose.captureWholeScreen("SettingsNoRecoveryKey", config, SETTINGS)
    }

    @Test
    @Config(application = StoppedSetupShelfApp::class)
    fun settingsAfterASetupThatStopped() {
        start()
        openSettings(shows = words(R.string.shelf_no_photos))
        compose.captureWholeScreen("SettingsSetupNotFinished", config, SETTINGS)
    }

    /** While Android cannot read the key file that says whether Shelf has its keys. */
    @Test
    fun settingsWhenTheRecoveryKeyCannotBeRead() {
        keyFileCannotBeRead("record")
        start()
        openSettings(shows = words(R.string.shelf_no_photos))
        compose.waitFor(hasContentDescription("Recovery key, Could not be read now"))
        compose.captureWholeScreen("SettingsKeyNotRead", config, SETTINGS)
    }

    /**
     * While nobody can tell whether the app lock is on. The first bytes of
     * the file that says so are cut off while Settings shows, and Settings
     * reads the keys again, as on the way back from a screen of the
     * recovery key. Leaving Shelf would lock it.
     */
    @Test
    fun settingsWhenTheAppLockCannotBeRead() {
        start()
        openSettings(shows = words(R.string.shelf_no_photos))
        val fileKey = File(app.filesDir, "shk-keys/file-key")
        fileKey.writeBytes(fileKey.readBytes().copyOf(4))
        checkNotNull(scenario).onActivity { ViewModelProvider(it)[KeysViewModel::class.java].refresh() }
        compose.waitFor(hasContentDescription("App lock, Needs repair"))
        compose.captureWholeScreen("SettingsAppLockNeedsRepair", config, SETTINGS)
    }

    /** With the owner's sentence about a recovery key made in another app. */
    @Test
    @Config(application = NewShelfApp::class)
    fun theDialogWhenTheRecoveryKeyIsFirstNeededForTheAppLock() {
        start()
        openSettings(shows = words(R.string.shelf_no_photos))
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
        compose.openTheNoticeOfTheWordList()
        compose.captureWholeScreen("LicenceNotice", config)
    }

    // The damaged file.

    /** The question in place of every screen, while `shelf.db` is damaged. */
    @Test
    fun damagedFile() {
        startWithADamagedFile()
        compose.captureWholeScreen("DamagedFile", config)
    }

    @Test
    fun damagedFileStartEmpty() {
        startWithADamagedFile()
        askToStartEmpty(R.string.shelf_damaged_start_empty)
        captureWindows("DamagedFileStartEmpty")
    }

    /** Settings from its top, with the section "Damaged file". */
    @Test
    fun settingsWithADamagedFile() {
        putDamagedAside(app, ShelfDatabase.FILE_NAME, threeDaysAgo, size = 2_400_000)
        start()
        openSettings(shows = words(SecurityR.string.sec_damaged_delete))
        captureWindows("SettingsDamagedFile")
    }

    @Test
    fun damagedFileDelete() {
        putDamagedAside(app, ShelfDatabase.FILE_NAME, threeDaysAgo, size = 2_400_000)
        askToDeleteWhatWasPutAside()
        captureWindows("DamagedFileDelete")
    }

    /** The question on a phone that lost `shelf.db`, but not the stream of a photo. */
    @Test
    fun lostFile() {
        loseDatabase(app, ShelfDatabase.PHOTOS_FOLDER)
        start(words(R.string.shelf_lost_title))
        compose.captureWholeScreen("LostFile", config)
    }

    @Test
    fun lostFileStartEmpty() {
        loseDatabase(app, ShelfDatabase.PHOTOS_FOLDER)
        start(words(R.string.shelf_lost_title))
        askToStartEmpty(R.string.shelf_lost_start_empty)
        captureWindows("LostFileStartEmpty")
    }

    @Test
    fun lostFileDelete() {
        putLostAside(app, ShelfDatabase.FILE_NAME, ShelfDatabase.PHOTOS_FOLDER, threeDaysAgo)
        askToDeleteWhatWasPutAside()
        captureWindows("LostFileDelete")
    }

    /** The question on a phone where only the write-ahead file of `shelf.db` is left. */
    @Test
    fun lostFileChanges() {
        loseAllButChanges(app, ShelfDatabase.FILE_NAME)
        start(words(R.string.shelf_lost_title))
        compose.captureWholeScreen("LostFileChanges", config)
    }

    @Test
    fun lostFileChangesStartEmpty() {
        loseAllButChanges(app, ShelfDatabase.FILE_NAME)
        start(words(R.string.shelf_lost_title))
        askToStartEmpty(R.string.shelf_lost_changes_start_empty)
        captureWindows("LostFileChangesStartEmpty")
    }

    @Test
    fun lostFileChangesDelete() {
        putChangesAside(app, ShelfDatabase.FILE_NAME, threeDaysAgo)
        askToDeleteWhatWasPutAside()
        captureWindows("LostFileChangesDelete")
    }

    /** The question on a phone where nothing of `shelf.db` is left. */
    @Test
    fun lostFileNothing() {
        loseEverything(app, ShelfDatabase.FILE_NAME)
        start(words(R.string.shelf_lost_title))
        compose.captureWholeScreen("LostFileNothing", config)
    }

    @Test
    fun lostFileNothingStartEmpty() {
        loseEverything(app, ShelfDatabase.FILE_NAME)
        start(words(R.string.shelf_lost_title))
        askToStartEmpty(R.string.shelf_lost_nothing_start_empty)
        captureWindows("LostFileNothingStartEmpty")
    }

    /** The app of the test. A file is lost before Shelf makes its objects, as at a start of the app, so before [testApp] gives them. */
    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    /** When a file was put aside. It is read before Shelf makes its objects, so it is not the test's clock. */
    private val threeDaysAgo = 1_797_163_200_000L

    private fun startWithADamagedFile() {
        start()
        findDamaged(testApp.test.services.databaseFile)
        compose.waitForText(words(R.string.shelf_damaged_title))
    }

    /** Presses **Start empty** in the question, and waits for the words [ask] of the next one. */
    private fun askToStartEmpty(@StringRes ask: Int) {
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(ask))
    }

    private fun askToDeleteWhatWasPutAside() {
        start()
        openSettings(shows = words(SecurityR.string.sec_damaged_delete))
        compose.tap(SecurityR.string.sec_damaged_delete)
        compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
    }

    /** One image of every window, such as a dialog over its screen, once the work has ended. [workEnds] is false for a test that holds it on purpose. */
    private fun captureWindows(name: String, workEnds: Boolean = true) {
        if (workEnds) compose.waitForTheWork()
        compose.waitUntilDrawn()
        captureScreenRoboImage("src/test/screenshots/${name}_${config.name}.png")
    }

    /** Starts Shelf on Items, and waits until it shows [ready]. */
    private fun start(ready: String = words(R.string.shelf_no_items_yet)) {
        pickerDocuments()
        scenario = ActivityScenario.launch(ShelfActivity::class.java)
        compose.waitForText(ready)
    }

    /**
     * Searches Items for [text], as typing would, but with no field
     * focused: the search waits 300 ms in real time, and a blinking cursor
     * would show or not by chance.
     */
    private fun search(text: String) = model<ItemsViewModel>().search(text)

    /** The ViewModel [T] of the screen of the test. */
    private inline fun <reified T : ViewModel> model(): T {
        lateinit var model: T
        checkNotNull(scenario).onActivity { model = ViewModelProvider(it)[T::class.java] }
        return model
    }

    private fun openPlaces() = compose.destination(R.string.shelf_places)

    /** Opens the place [name], and waits for the row of [itsItem] and for its photo. */
    private fun openThePlace(name: String, itsItem: String) {
        compose.openPlace(name)
        compose.waitFor(rowMatcher(itsItem))
        compose.waitForTheWork()
    }

    private fun openTheDialogOfANewPlace() {
        start()
        openPlaces()
        compose.tap(R.string.shelf_new_place)
        compose.waitFor(PLACE_NAME)
    }

    private fun openSettings(shows: String) {
        compose.openSettings()
        compose.waitForText(shows, substring = true)
        compose.waitForText(words(R.string.shelf_version))
    }

    /** Opens the form of the folding chair, and waits until its photos are decoded. */
    private fun openTheForm() {
        compose.openItem("Folding chair, ")
        compose.waitForTheWork()
    }

    /** Opens the second of the three photos of the folding chair in the photo view. */
    private fun openThePhotoView() {
        seed { newChair(photos = threePhotos()) }
        start(ready = "Folding chair")
        openTheForm()
        compose.openPhoto(2, count = 3)
    }

    /** Picks the document [name] with [bytes] in the photo picker of the open form. [beforeItIsRead] runs while the picker shows. */
    private fun pick(name: String, bytes: ByteArray, beforeItIsRead: () -> Unit = {}) {
        compose.tap(R.string.shelf_choose_photos)
        val shown = checkNotNull(scenario)
        compose.waitForOpened(shown) { it.action == MediaStore.ACTION_PICK_IMAGES }
        val picked = document(name, bytes)
        beforeItIsRead()
        compose.theOpenedScreenCloses(shown, pickedAnswer(picked))
    }

    private fun threePhotos() = listOf(newPhoto(Color.rgb(200, 120, 40)), newPhoto(Color.rgb(40, 140, 80)), newPhoto(Color.rgb(60, 90, 200)))

    /**
     * Storage room, with the folding chairs, a box of cables with the
     * longest name and spot, and a lamp; the place with the longest name,
     * with a tent; Garage, with nothing; and a drill in no place.
     */
    private fun seedShelf() {
        val (chairs, tent) = threePhotos()
        seed {
            val storageRoom = newPlace("Storage room")
            newItem("Folding chair", storageRoom, "Box 3, top shelf", pieces = 2, note = "The drill is behind them", photos = listOf(chairs))
            newItem(LONG_NAME, storageRoom, LONG_SPOT, pieces = 1_200)
            newItem("Lamp", storageRoom)
            newItem("Tent", newPlace(LONG_PLACE), spot = "Left wall", photos = listOf(tent))
            newPlace("Garage")
            newItem("Drill")
        }
    }

    companion object {
        /** A name of 100 characters, the most a name has. */
        private val LONG_NAME = "Cables for the old printer, the camera and two phones that nobody has had for at least ten years".padEnd(100, '.')

        /** A spot of 100 characters, the most a spot has. */
        private val LONG_SPOT = "Behind the winter tyres, in the second blue box from the left, under the bag with the sleeping mats".padEnd(100, '.')

        /** A name of 60 characters, the most a place has. */
        private val LONG_PLACE = "The small room under the stairs of the house in the village".padEnd(60, '.')

        /** Settings, the part that scrolls and holds Version: not the navigation rail beside it on a tablet, which has a scroll action too. */
        private val SETTINGS
            get() = hasScrollAction() and hasAnyDescendant(hasText(words(R.string.shelf_version)))

        /** The form, in its sheet: the part that scrolls and holds Save. */
        private val FORM
            get() = hasScrollAction() and hasAnyDescendant(hasText(words(R.string.shelf_save)))

        /** A list of rows, not the navigation rail beside it on a tablet, which has a scroll action too. */
        private val LIST = hasScrollAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.CollectionInfo)

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
