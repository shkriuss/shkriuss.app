package app.shkriuss.photos

import android.app.Application
import android.graphics.Color
import androidx.annotation.StringRes
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.photos.files.FilesPicked
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.findDamaged
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.loseAllButChanges
import app.shkriuss.core.testing.loseDatabase
import app.shkriuss.core.testing.loseEverything
import app.shkriuss.core.testing.putChangesAside
import app.shkriuss.core.testing.putDamagedAside
import app.shkriuss.core.testing.putLostAside
import app.shkriuss.core.testing.refuseReadsOfShown
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.waitUntilDrawn
import app.shkriuss.core.testing.words
import app.shkriuss.core.testing.writeTo
import app.shkriuss.feature.photos.PhotosMessage
import app.shkriuss.feature.photos.R
import app.shkriuss.feature.photos.data.PhotoEntity
import app.shkriuss.feature.photos.data.PhotosDatabase
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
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
 * Screenshots of every screen, dialog and menu of Photos in the four
 * standard configurations (docs/apps/photos/spec.md, "Screens").
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedPhotosApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhotosScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    /** Holds a photo that is being added, so that what shows meanwhile stays. */
    private val held = CountDownLatch(1)
    private lateinit var shown: ActivityScenario<PhotosActivity>

    @Before
    fun aStorageApp() {
        StorageApp.start()
        use24HourClock()
    }

    @After
    fun letTheWorkEnd() = held.countDown()

    /** Starts Photos, and does [test] while it shows. */
    private fun photos(test: () -> Unit): Unit = ActivityScenario.launch(PhotosActivity::class.java).use {
        shown = it
        compose.waitForTheWork()
        test()
    }

    private fun captureScreen(name: String) = compose.captureWholeScreen(name, config)

    /** Every window as it is, without going down: for a menu or a small dialog. */
    private fun captureWindows(name: String) {
        compose.waitForTheWork()
        compose.waitUntilDrawn()
        captureScreenRoboImage("src/test/screenshots/${name}_${config.name}.png")
    }

    private fun refuseReads() {
        testApp.test.database.refuseReadsOfShown(PhotoEntity.TABLE)
        testApp.test.database.writeTo(PhotoEntity.TABLE)
        compose.waitForText(words(R.string.photos_could_not_open))
    }

    // The timeline.

    @Test
    fun timelineEmpty() = photos { captureScreen("TimelineEmpty") }

    /** A tall, a wide and a small photo, a video without a picture, and a photo that is not on the phone. */
    @Test
    fun timeline() {
        aFewPhotos()
        removeTheStreamOf(photo("2026-12-24T07:10"))
        photos { captureScreen("Timeline") }
    }

    @Test
    fun timelineChoosing() {
        aFewPhotos()
        photos {
            compose.longPress("Photo, July 2")
            compose.tap(rowMatcher("Photo, December 24, 2026, 14:05"))
            captureScreen("TimelineChoosing")
        }
    }

    @Test
    fun timelineWhenTheDatabaseCannotBeRead() {
        aFewPhotos()
        photos {
            refuseReads()
            captureScreen("TimelineCouldNotOpen")
        }
    }

    @Test
    fun menuOfTheTimeline() {
        aFewPhotos()
        photos {
            compose.openMenu()
            captureWindows("TimelineMenu")
        }
    }

    @Test
    fun goToADate() {
        aFewPhotos()
        photos {
            compose.openMenu()
            compose.tap(R.string.photos_go_to_a_date)
            captureWindows("GoToADate")
        }
    }

    @Test
    fun menuOfAdd() = photos {
        compose.tap(R.string.photos_add)
        captureWindows("AddMenu")
    }

    // Adding photos.

    @Test
    fun theDialogAboutTheOriginals() = photos {
        compose.pressAdd()
        captureWindows("Originals")
    }

    /** The second of three, half of which is written. The storage app does not give the rest. */
    @Test
    fun adding() {
        aFewPhotos()
        photos {
            val film = HeldFile("Film of the garden.mp4", size = 6_000_000, heldAfter = 3_000_000, held)
            testApp.test.services.adds.add(FilesPicked(listOf(HeldFile("beach.jpg", size = 1_000), film, HeldFile("tree.jpg", size = 10))), null)
            compose.waitForText(words(R.string.photos_adding, "2", "3"))
            compose.waitUntil(WAIT_MILLIS) { (testApp.test.services.adds.state.value?.now?.written ?: 0) >= 3_000_000 }
            compose.captureWholeScreen("Adding", config, workEnds = false)
        }
    }

    /** One more is here already, and one is added. */
    private fun addFourOfWhichTwoAreRefused() {
        compose.addPhotos(
            shown,
            StorageApp.document("Wedding.mp4", type = "video/mp4", size = 7_000_000_000),
            StorageApp.document("beach.jpg", hills(), modifiedAt = moment("2026-12-24T14:05")),
            StorageApp.document("garden.jpg", hills(Color.rgb(170, 220, 190)), modifiedAt = moment("2026-12-26T08:00")),
            StorageApp.document("Film of the garden.mp4", ByteArray(1_000), "video/mp4", size = 6_000_000),
        )
        compose.waitForText(words(R.string.photos_show))
    }

    @Test
    fun somePhotosWereNotAdded() {
        aFewPhotos()
        photos {
            addFourOfWhichTwoAreRefused()
            captureScreen("NotAdded")
        }
    }

    @Test
    fun thePhotosThatWereNotAdded() {
        aFewPhotos()
        photos {
            addFourOfWhichTwoAreRefused()
            compose.tap(R.string.photos_show)
            captureWindows("NotAddedDialog")
        }
    }

    @Test
    fun photosStoppedWhileItAddedPhotos() {
        aFewPhotos()
        testApp.test.services.phone.keepAdding(300)
        testApp.test.services.start()
        photos {
            compose.waitForText("Photos stopped while it added 300 photos and videos.", substring = true)
            captureScreen("AddingInterrupted")
        }
    }

    // The snackbar.

    @Test
    fun photosMovedToTheTrash() {
        aFewPhotos()
        photos {
            compose.longPress("Photo, July 2")
            compose.tap(rowMatcher("Video, "))
            compose.tap(R.string.photos_move_to_trash)
            compose.waitForText("2 photos moved to the trash")
            captureScreen("SnackbarUndo")
        }
    }

    /** The longest words of the snackbar. */
    @Test
    fun aChangeThatWasRefused() {
        aFewPhotos()
        photos {
            testApp.test.services.snackbars.tell(PhotosMessage.NotChanged)
            compose.waitForText(words(R.string.photos_could_not_change))
            captureScreen("SnackbarNotChanged")
        }
    }

    // The albums.

    /** Trips with a photo as its newest, Home with a video, a long name, and an empty one. */
    private fun someAlbums(): FewPhotos = aFewPhotos().also {
        newAlbum("Trips", *it.christmas.toTypedArray(), it.old)
        newAlbum("Home", it.video)
        newAlbum("The garden through the year, from the first snow to the last apples", it.today)
        newAlbum("Later")
    }

    private fun inTrips(test: () -> Unit) = photos {
        compose.destination(R.string.photos_albums)
        compose.tap(rowMatcher("Trips, album"))
        compose.waitFor(title("Trips"))
        compose.waitForTheWork()
        test()
    }

    @Test
    fun albumsEmpty() = photos {
        compose.destination(R.string.photos_albums)
        captureScreen("AlbumsEmpty")
    }

    @Test
    fun albums() {
        someAlbums()
        photos {
            compose.destination(R.string.photos_albums)
            captureScreen("Albums")
        }
    }

    @Test
    fun albumsWhenTheDatabaseCannotBeRead() {
        someAlbums()
        photos {
            compose.destination(R.string.photos_albums)
            refuseReads()
            captureScreen("AlbumsCouldNotOpen")
        }
    }

    @Test
    fun album() {
        someAlbums()
        inTrips { captureScreen("Album") }
    }

    @Test
    fun albumWithoutPhotos() {
        newAlbum("Trips")
        inTrips { captureScreen("AlbumEmpty") }
    }

    @Test
    fun menuOfAnAlbum() {
        someAlbums()
        inTrips {
            compose.openMenu()
            captureWindows("AlbumMenu")
        }
    }

    @Test
    fun menuWhilePhotosOfAnAlbumAreChosen() {
        someAlbums()
        inTrips {
            compose.longPress("Photo, December 24, 2026, 14:05")
            compose.openMenu()
            captureWindows("AlbumChoosingMenu")
        }
    }

    @Test
    fun newAlbumWithATakenName() {
        newAlbum("Trips")
        photos {
            compose.destination(R.string.photos_albums)
            compose.tap(R.string.photos_new_album)
            compose.saveAs("trips")
            compose.waitFor(hasError(words(R.string.photos_name_taken)))
            captureWindows("NewAlbumTaken")
        }
    }

    /** The whole name is selected. */
    @Test
    fun renameAnAlbum() {
        someAlbums()
        inTrips {
            compose.openMenu()
            compose.tap(R.string.photos_rename)
            captureWindows("RenameAlbum")
        }
    }

    @Test
    fun deleteAnAlbum() {
        someAlbums()
        inTrips {
            compose.openMenu()
            compose.tap(R.string.photos_delete_album)
            compose.waitForText("Delete the album “Trips”?")
            captureWindows("DeleteAlbum")
        }
    }

    @Test
    fun addToAlbum() {
        someAlbums()
        photos {
            compose.longPress("Photo, July 2")
            compose.openMenu()
            compose.tap(R.string.photos_add_to_album)
            compose.waitFor(inTheSheet(hasText("Trips")))
            captureWindows("AddToAlbum")
        }
    }

    // Trash.

    /** A photo that went now, a video of 18 days ago, and a photo on its last day. */
    private fun aTrash() {
        val photos = aFewPhotos()
        at(moment("2026-11-26T18:00")) { trash(photos.old) }
        at(moment("2026-12-08T12:00")) { trash(photos.video) }
        trash(photos.christmas.first())
    }

    @Test
    fun trashEmpty() = photos {
        compose.destination(R.string.photos_trash)
        captureScreen("TrashEmpty")
    }

    @Test
    fun trash() {
        aTrash()
        photos {
            compose.destination(R.string.photos_trash)
            captureScreen("Trash")
        }
    }

    @Test
    fun menuOfTheTrash() {
        aTrash()
        photos {
            compose.destination(R.string.photos_trash)
            compose.tap(rowMatcher("Video, "))
            captureWindows("TrashMenu")
        }
    }

    @Test
    fun trashChoosing() {
        aTrash()
        photos {
            compose.destination(R.string.photos_trash)
            compose.longPress("Video, ")
            captureScreen("TrashChoosing")
        }
    }

    @Test
    fun eraseQuestion() {
        aTrash()
        photos {
            compose.destination(R.string.photos_trash)
            compose.openMenu()
            compose.tap(R.string.photos_empty_trash)
            compose.waitForText("Erase 2 photos and 1 video?")
            captureWindows("EraseQuestion")
        }
    }

    @Test
    fun trashWhenTheDatabaseCannotBeRead() {
        aTrash()
        photos {
            compose.destination(R.string.photos_trash)
            refuseReads()
            captureScreen("TrashCouldNotOpen")
        }
    }

    // Settings.

    @Test
    fun settings() {
        aTrash()
        photos {
            compose.destination(R.string.photos_settings)
            captureScreen("Settings")
        }
    }

    @Test
    fun settingsWithNoPhotos() = photos {
        compose.destination(R.string.photos_settings)
        captureScreen("SettingsNoPhotos")
    }

    @Test
    fun settingsWhenTheDatabaseCannotBeRead() {
        aFewPhotos()
        photos {
            compose.destination(R.string.photos_settings)
            refuseReads()
            captureScreen("SettingsCouldNotOpen")
        }
    }

    @Test
    fun licences() = photos {
        compose.openLicences()
        captureScreen("Licences")
    }

    /** The shortest licence, so that the whole notice fits in a few images. */
    @Test
    fun theNoticeOfOnePartOfLicences() = photos {
        compose.openTheNoticeOfTheWordList()
        captureScreen("LicenceNotice")
    }

    // The damaged or lost database file. Its words are Photos' own.

    @Test
    fun damagedFile() {
        withADamagedFile { captureScreen("DamagedFile") }
    }

    @Test
    fun damagedFileStartEmpty() {
        withADamagedFile {
            askToStartEmpty(R.string.photos_damaged_start_empty)
            captureWindows("DamagedFileStartEmpty")
        }
    }

    /** Settings from its top, with the section "Damaged file". */
    @Test
    fun settingsWithADamagedFile() {
        putDamagedAside(app, PhotosDatabase.FILE_NAME, threeDaysAgo, size = 2_400_000)
        photos {
            compose.destination(R.string.photos_settings)
            compose.waitForText(words(SecurityR.string.sec_damaged_delete))
            captureWindows("SettingsDamagedFile")
        }
    }

    @Test
    fun damagedFileDelete() {
        putDamagedAside(app, PhotosDatabase.FILE_NAME, threeDaysAgo, size = 2_400_000)
        askToDeleteWhatWasPutAside("DamagedFileDelete")
    }

    /** The question on a phone that lost `photos.db`, but not the stream of a file. */
    @Test
    fun lostFile() {
        loseDatabase(app, PhotosDatabase.FILES_FOLDER)
        photos { captureScreen("LostFile") }
    }

    @Test
    fun lostFileStartEmpty() {
        loseDatabase(app, PhotosDatabase.FILES_FOLDER)
        photos {
            askToStartEmpty(R.string.photos_lost_start_empty)
            captureWindows("LostFileStartEmpty")
        }
    }

    @Test
    fun lostFileDelete() {
        putLostAside(app, PhotosDatabase.FILE_NAME, PhotosDatabase.FILES_FOLDER, threeDaysAgo)
        askToDeleteWhatWasPutAside("LostFileDelete")
    }

    /** The question on a phone where only the write-ahead file of `photos.db` is left. */
    @Test
    fun lostFileChanges() {
        loseAllButChanges(app, PhotosDatabase.FILE_NAME)
        photos { captureScreen("LostFileChanges") }
    }

    @Test
    fun lostFileChangesStartEmpty() {
        loseAllButChanges(app, PhotosDatabase.FILE_NAME)
        photos {
            askToStartEmpty(R.string.photos_lost_changes_start_empty)
            captureWindows("LostFileChangesStartEmpty")
        }
    }

    @Test
    fun lostFileChangesDelete() {
        putChangesAside(app, PhotosDatabase.FILE_NAME, threeDaysAgo)
        askToDeleteWhatWasPutAside("LostFileChangesDelete")
    }

    /** The question on a phone where nothing of `photos.db` is left. */
    @Test
    fun lostFileNothing() {
        loseEverything(app, PhotosDatabase.FILE_NAME)
        photos { captureScreen("LostFileNothing") }
    }

    @Test
    fun lostFileNothingStartEmpty() {
        loseEverything(app, PhotosDatabase.FILE_NAME)
        photos {
            askToStartEmpty(R.string.photos_lost_nothing_start_empty)
            captureWindows("LostFileNothingStartEmpty")
        }
    }

    /** The app of the test. A file is lost before Photos makes its objects, as at a start of the app, so before [testApp] gives them. */
    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    /** When a file was put aside. It is read before Photos makes its objects, so it is not the test's clock. */
    private val threeDaysAgo = 1_797_163_200_000L

    private fun withADamagedFile(test: () -> Unit) = photos {
        findDamaged(testApp.test.services.databaseFile)
        compose.waitForText(words(R.string.photos_damaged_title))
        test()
    }

    /** Presses **Start empty** in the question, and waits for the words [ask] of the next one. */
    private fun askToStartEmpty(@StringRes ask: Int) {
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(ask))
    }

    private fun askToDeleteWhatWasPutAside(name: String) = photos {
        compose.destination(R.string.photos_settings)
        compose.tap(SecurityR.string.sec_damaged_delete)
        compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
        captureWindows(name)
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
