package app.shkriuss.drive

import android.app.Application
import androidx.annotation.StringRes
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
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
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.waitUntilDrawn
import app.shkriuss.core.testing.words
import app.shkriuss.feature.drive.DriveMessage
import app.shkriuss.feature.drive.FIRST_LEVEL
import app.shkriuss.feature.drive.FilesViewModel
import app.shkriuss.feature.drive.R
import app.shkriuss.feature.drive.data.DriveDatabase
import app.shkriuss.feature.drive.data.FileEntity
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
 * Screenshots of every screen, sheet, dialog and menu of Drive in the four
 * standard configurations (docs/apps/drive/spec.md, "Screens").
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedDriveApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DriveScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    /** Holds a document that is being read or written, so that what shows meanwhile stays. */
    private val held = CountDownLatch(1)
    private lateinit var shown: ActivityScenario<DriveActivity>

    @Before
    fun aStorageApp() {
        StorageApp.start()
        use24HourClock()
    }

    @After
    fun letTheWorkEnd() {
        held.countDown()
        StorageApp.onOpen = {}
    }

    /** Starts Drive, and does [test] while it shows. */
    private fun drive(test: () -> Unit): Unit = ActivityScenario.launch(DriveActivity::class.java).use {
        shown = it
        compose.waitForTheWork()
        test()
    }

    private fun captureScreen(name: String) = compose.captureWholeScreen(name, config)

    /** Every window as it is, without going down: for a menu, a small dialog, or the sheet. [workEnds] is false if the test holds the work. */
    private fun captureWindows(name: String, workEnds: Boolean = true) {
        if (workEnds) compose.waitForTheWork()
        compose.waitUntilDrawn()
        captureScreenRoboImage("src/test/screenshots/${name}_${config.name}.png")
    }

    // Files.

    @Test
    fun filesEmpty() = drive { captureScreen("FilesEmpty") }

    @Test
    fun files() {
        aFewThings()
        drive { captureScreen("Files") }
    }

    @Test
    fun filesFolder() {
        aFewThings()
        drive {
            compose.openFolder("Trips")
            captureScreen("FilesFolder")
        }
    }

    @Test
    fun filesEmptyFolder() {
        aFewThings()
        drive {
            compose.openFolder("Receipts")
            captureScreen("FilesEmptyFolder")
        }
    }

    /** The match is bold, and the place is under the name. */
    @Test
    fun filesSearch() {
        aFewThings()
        drive {
            search("HA")
            compose.waitFor(rowMatcher("Map of the harbour.pdf"))
            captureScreen("FilesSearch")
        }
    }

    @Test
    fun filesNoMatch() {
        aFewThings()
        drive {
            search("passport")
            compose.waitForText(words(R.string.drive_no_match, "passport"))
            captureScreen("FilesNoMatch")
        }
    }

    @Test
    fun filesChoosing() {
        aFewThings()
        drive {
            compose.longPress("Trips")
            compose.tap(rowMatcher("House rules.txt"))
            captureScreen("FilesChoosing")
        }
    }

    /** Files that cannot be opened say why, and one that is long breaks into lines. */
    @Test
    fun filesThatCannotBeOpened() {
        removeTheStreamOf(file("Map.pdf", 830_000))
        cutTheStreamOf(file("Garden.jpg", 3_100_000, "image/jpeg"))
        damageTheKeyOf(file("Interview.m4a", 18_300_000, "audio/mp4"))
        file("A name that is much longer than one line of the screen, as a storage app gives it.txt", 12, "text/plain")
        drive { captureScreen("FilesCannotBeOpened") }
    }

    @Test
    fun filesWhenTheDatabaseCannotBeRead() {
        aFewThings()
        drive {
            refuseReadsOf(FileEntity.TABLE)
            compose.waitForText(words(R.string.drive_could_not_open))
            captureScreen("FilesCouldNotOpen")
        }
    }

    @Test
    fun menuOfAFile() {
        aFewThings()
        drive {
            compose.openMenuOfRow("Garden.jpg, ")
            captureWindows("FilesMenu")
        }
    }

    @Test
    fun menuOfAFolder() {
        aFewThings()
        drive {
            compose.openFolder("Trips")
            compose.openMenu()
            captureWindows("FolderMenu")
        }
    }

    @Test
    fun menuOfAdd() = drive {
        compose.tap(R.string.drive_add)
        captureWindows("AddMenu")
    }

    @Test
    fun sortBy() {
        aFewThings()
        drive {
            compose.openMenu()
            compose.tap(R.string.drive_sort_by)
            captureWindows("SortBy")
        }
    }

    // A file, and what the menus open.

    @Test
    fun aFile() {
        aFewThings()
        drive {
            compose.openFile("Insurance 2026.pdf")
            captureScreen("File")
        }
    }

    @Test
    fun aFileOfAnUnknownKind() {
        file("Old letters.zip", 48_900_000, "application/zip")
        drive {
            compose.openFile("Old letters.zip")
            captureScreen("FileOfAnUnknownKind")
        }
    }

    @Test
    fun aText() {
        // With a line from right to left, and a table with tabs.
        val more = "\nדירה 4: נא לסגור את Wi-Fi בלילה!\n\nRoom\tPrice\n12\t30\n"
        fileOf("House rules.txt", houseRules(12) + more.toByteArray())
        drive {
            compose.openFile("House rules.txt")
            compose.waitForText("Please leave your shoes", substring = true)
            captureScreen("Text")
        }
    }

    @Test
    fun aTextThatLoads() {
        fileOf("House rules.txt", houseRules(12))
        drive {
            testApp.test.services.onScreen(false)
            compose.openFile("House rules.txt")
            compose.waitForText(words(R.string.drive_opening))
            captureScreen("TextLoads")
            testApp.test.services.onScreen(true)
        }
    }

    @Test
    fun aTextThatIsTooLarge() {
        file("Messages.txt", 1_000_001, "text/plain")
        drive {
            compose.openFile("Messages.txt")
            compose.waitForText(words(R.string.drive_too_large_to_show), substring = true)
            captureScreen("TextTooLarge")
        }
    }

    @Test
    fun aFileThatCannotBeOpened() {
        removeTheStreamOf(file("Map of the harbour.pdf", 830_000))
        drive {
            compose.openFile("Map of the harbour.pdf")
            captureScreen("FileCannotBeOpened")
        }
    }

    @Test
    fun detailsOfAFile() {
        aFewThings()
        drive {
            compose.openFolder("Trips")
            compose.actionOfRow("ticket.jpg", R.string.drive_details)
            compose.waitFor(hasText(words(R.string.drive_ok)))
            captureWindows("DetailsFile")
        }
    }

    @Test
    fun detailsOfAFolder() {
        aFewThings()
        drive {
            compose.actionOfRow("Trips", R.string.drive_details)
            compose.waitFor(hasText(words(R.string.drive_ok)))
            captureWindows("DetailsFolder")
        }
    }

    // Naming and moving.

    @Test
    fun newFolder() = drive {
        compose.add(R.string.drive_new_folder)
        captureWindows("NewFolder")
    }

    @Test
    fun newFolderWithATakenName() {
        aFewThings()
        drive {
            compose.add(R.string.drive_new_folder)
            compose.onNode(NAME).performTextReplacement("trips")
            compose.tap(inTheDialog(R.string.drive_save))
            compose.waitFor(hasError(words(R.string.drive_name_taken)))
            captureWindows("NewFolderTaken")
        }
    }

    /** The part before the ending is selected. */
    @Test
    fun rename() {
        aFewThings()
        drive {
            compose.actionOfRow("Insurance 2026.pdf", R.string.drive_rename)
            captureWindows("Rename")
        }
    }

    @Test
    fun move() {
        aFewThings()
        drive {
            compose.actionOfRow("Garden.jpg", R.string.drive_move)
            compose.waitFor(inTheSheet(hasText("Trips")))
            captureWindows("Move")
        }
    }

    /** One level further down, with the way up, and **Move here** on. */
    @Test
    fun moveIntoAFolder() {
        aFewThings()
        drive {
            compose.actionOfRow("Garden.jpg", R.string.drive_move)
            compose.tap(inTheSheet(hasText("Trips")))
            compose.waitFor(inTheSheet(hasText("Norway")))
            captureWindows("MoveIntoAFolder")
        }
    }

    @Test
    fun moveRefused() {
        aFewThings()
        drive {
            compose.actionOfRow("Garden.jpg", R.string.drive_move)
            compose.tap(inTheSheet(hasText("Receipts")))
            compose.waitForText(words(R.string.drive_no_folders_here))
            refuseWritesTo(FileEntity.TABLE)
            compose.tap(R.string.drive_move_here)
            compose.waitForText(words(R.string.drive_could_not_change))
            captureWindows("MoveRefused")
        }
    }

    // Adding files, and saving a copy.

    @Test
    fun theDialogAboutTheOriginals() = drive {
        compose.add(R.string.drive_add_files)
        captureWindows("Originals")
    }

    /** The second of three files, half of which is written. The storage app does not give the rest. */
    @Test
    fun adding() {
        aFewThings()
        drive {
            val film = HeldFile("Film of the garden.mp4", size = 6_000_000, heldAfter = 3_000_000, held)
            testApp.test.services.adds.add(FilesPicked(listOf(HeldFile("ticket.jpg", size = 1_000), film, HeldFile("notes.txt", size = 10))), FIRST_LEVEL)
            compose.waitForText(words(R.string.drive_adding, "2", "3"))
            compose.waitUntil(WAIT_MILLIS) { (testApp.test.services.adds.state.value?.now?.written ?: 0) >= 3_000_000 }
            compose.captureWholeScreen("Adding", config, workEnds = false)
        }
    }

    private fun addThreeOfWhichTwoAreRefused() {
        compose.addFiles(
            shown,
            StorageApp.document("Disk image.iso", type = "application/octet-stream", size = 7_000_000_000),
            StorageApp.document("ticket.jpg", ByteArray(1_000), "image/jpeg"),
            StorageApp.document("Film of the garden.mp4", ByteArray(1_000), "video/mp4", size = 6_000_000),
        )
        compose.waitForText(words(R.string.drive_show))
    }

    @Test
    fun someFilesWereNotAdded() {
        aFewThings()
        drive {
            addThreeOfWhichTwoAreRefused()
            captureScreen("NotAdded")
        }
    }

    @Test
    fun theFilesThatWereNotAdded() {
        aFewThings()
        drive {
            addThreeOfWhichTwoAreRefused()
            compose.tap(R.string.drive_show)
            captureWindows("NotAddedDialog")
        }
    }

    @Test
    fun driveStoppedWhileItAddedFiles() {
        aFewThings()
        testApp.test.services.phone.files.keepAdding(300)
        testApp.test.services.start()
        drive {
            compose.waitForText("Drive stopped while it added 300 files.", substring = true)
            captureScreen("AddingInterrupted")
        }
    }

    @Test
    fun savingACopy() {
        fileOf("House rules.txt", ByteArray(4_210) { 'a'.code.toByte() })
        StorageApp.onOpen = { held.await() }
        drive {
            compose.saveACopyOf("House rules.txt", shown, StorageApp.document("House rules.txt", type = "text/plain"))
            compose.waitForText(words(R.string.drive_saving_copy))
            captureWindows("SavingACopy", workEnds = false)
        }
    }

    // The snackbar.

    @Test
    fun itemsMovedToTheTrash() {
        aFewThings()
        drive {
            compose.longPress("Trips")
            compose.tap(rowMatcher("House rules.txt"))
            compose.tap(R.string.drive_move_to_trash)
            compose.waitForText("2 items moved to the trash")
            captureScreen("SnackbarUndo")
        }
    }

    /** The longest words of the snackbar. */
    @Test
    fun aCopyThatWasStopped() {
        aFewThings()
        drive {
            testApp.test.services.snackbars.tell(DriveMessage.CopyStopped)
            compose.waitForText(words(R.string.drive_copy_stopped))
            captureScreen("SnackbarCopyStopped")
        }
    }

    // Trash.

    /** A folder, a file of 12 days ago, and one on its last day. */
    private fun aTrash() {
        val things = aFewThings()
        val old = file("Old map.pdf", 830_000)
        val film = file("Film.mp4", 1_260_000_000, "video/mp4")
        at(november(17)) { trash(old) }
        at(november(28)) { trash(film) }
        at(testApp.test.clock.nowMillis - 60_000) { trash(things.trips) }
    }

    @Test
    fun trashEmpty() = drive {
        compose.destination(R.string.drive_trash)
        captureScreen("TrashEmpty")
    }

    @Test
    fun trash() {
        aTrash()
        drive {
            compose.destination(R.string.drive_trash)
            captureScreen("Trash")
        }
    }

    @Test
    fun menuOfTheTrash() {
        aTrash()
        drive {
            compose.destination(R.string.drive_trash)
            compose.tap(rowMatcher("Film.mp4"))
            captureWindows("TrashMenu")
        }
    }

    @Test
    fun trashChoosing() {
        aTrash()
        drive {
            compose.destination(R.string.drive_trash)
            compose.longPress("Film.mp4")
            captureScreen("TrashChoosing")
        }
    }

    @Test
    fun eraseQuestion() {
        aTrash()
        drive {
            compose.destination(R.string.drive_trash)
            compose.openMenu()
            compose.tap(R.string.drive_empty_trash)
            compose.waitForText("Erase 3 items?")
            captureWindows("EraseQuestion")
        }
    }

    @Test
    fun trashWhenTheDatabaseCannotBeRead() {
        aTrash()
        drive {
            compose.destination(R.string.drive_trash)
            refuseReadsOf(FileEntity.TABLE)
            compose.waitForText(words(R.string.drive_could_not_open))
            captureScreen("TrashCouldNotOpen")
        }
    }

    // Settings.

    @Test
    fun settings() {
        aTrash()
        drive {
            compose.destination(R.string.drive_settings)
            captureScreen("Settings")
        }
    }

    @Test
    fun settingsWithNoFiles() = drive {
        compose.destination(R.string.drive_settings)
        captureScreen("SettingsNoFiles")
    }

    @Test
    fun settingsWhenTheDatabaseCannotBeRead() {
        aFewThings()
        drive {
            compose.destination(R.string.drive_settings)
            refuseReadsOf(FileEntity.TABLE)
            compose.waitForText(words(R.string.drive_could_not_open))
            captureScreen("SettingsCouldNotOpen")
        }
    }

    @Test
    fun licences() = drive {
        compose.openLicences()
        captureScreen("Licences")
    }

    /** The shortest licence, so that the whole notice fits in a few images. */
    @Test
    fun theNoticeOfOnePartOfLicences() = drive {
        compose.openTheNoticeOfTheWordList()
        captureScreen("LicenceNotice")
    }

    // The damaged or lost database file. Its words are Drive's own.

    @Test
    fun damagedFile() {
        withADamagedFile { captureScreen("DamagedFile") }
    }

    @Test
    fun damagedFileStartEmpty() {
        withADamagedFile {
            askToStartEmpty(R.string.drive_damaged_start_empty)
            captureWindows("DamagedFileStartEmpty")
        }
    }

    /** Settings from its top, with the section "Damaged file". */
    @Test
    fun settingsWithADamagedFile() {
        putDamagedAside(app, DriveDatabase.FILE_NAME, threeDaysAgo, size = 2_400_000)
        drive {
            compose.destination(R.string.drive_settings)
            compose.waitForText(words(SecurityR.string.sec_damaged_delete))
            captureWindows("SettingsDamagedFile")
        }
    }

    @Test
    fun damagedFileDelete() {
        putDamagedAside(app, DriveDatabase.FILE_NAME, threeDaysAgo, size = 2_400_000)
        askToDeleteWhatWasPutAside("DamagedFileDelete")
    }

    /** The question on a phone that lost `drive.db`, but not the stream of a file. */
    @Test
    fun lostFile() {
        loseDatabase(app, DriveDatabase.FILES_FOLDER)
        drive { captureScreen("LostFile") }
    }

    @Test
    fun lostFileStartEmpty() {
        loseDatabase(app, DriveDatabase.FILES_FOLDER)
        drive {
            askToStartEmpty(R.string.drive_lost_start_empty)
            captureWindows("LostFileStartEmpty")
        }
    }

    @Test
    fun lostFileDelete() {
        putLostAside(app, DriveDatabase.FILE_NAME, DriveDatabase.FILES_FOLDER, threeDaysAgo)
        askToDeleteWhatWasPutAside("LostFileDelete")
    }

    /** The question on a phone where only the write-ahead file of `drive.db` is left. */
    @Test
    fun lostFileChanges() {
        loseAllButChanges(app, DriveDatabase.FILE_NAME)
        drive { captureScreen("LostFileChanges") }
    }

    @Test
    fun lostFileChangesStartEmpty() {
        loseAllButChanges(app, DriveDatabase.FILE_NAME)
        drive {
            askToStartEmpty(R.string.drive_lost_changes_start_empty)
            captureWindows("LostFileChangesStartEmpty")
        }
    }

    @Test
    fun lostFileChangesDelete() {
        putChangesAside(app, DriveDatabase.FILE_NAME, threeDaysAgo)
        askToDeleteWhatWasPutAside("LostFileChangesDelete")
    }

    /** The question on a phone where nothing of `drive.db` is left. */
    @Test
    fun lostFileNothing() {
        loseEverything(app, DriveDatabase.FILE_NAME)
        drive { captureScreen("LostFileNothing") }
    }

    @Test
    fun lostFileNothingStartEmpty() {
        loseEverything(app, DriveDatabase.FILE_NAME)
        drive {
            askToStartEmpty(R.string.drive_lost_nothing_start_empty)
            captureWindows("LostFileNothingStartEmpty")
        }
    }

    /** The app of the test. A file is lost before Drive makes its objects, as at a start of the app, so before [testApp] gives them. */
    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    /** When a file was put aside. It is read before Drive makes its objects, so it is not the test's clock. */
    private val threeDaysAgo = 1_797_163_200_000L

    private fun withADamagedFile(test: () -> Unit) = drive {
        findDamaged(testApp.test.services.databaseFile)
        compose.waitForText(words(R.string.drive_damaged_title))
        test()
    }

    /** Presses **Start empty** in the question, and waits for the words [ask] of the next one. */
    private fun askToStartEmpty(@StringRes ask: Int) {
        compose.tap(SecurityR.string.sec_damaged_start_empty)
        compose.waitForText(words(ask))
    }

    private fun askToDeleteWhatWasPutAside(name: String) = drive {
        compose.destination(R.string.drive_settings)
        compose.tap(SecurityR.string.sec_damaged_delete)
        compose.waitForText(words(SecurityR.string.sec_damaged_delete_question))
        captureWindows(name)
    }

    /**
     * Searches for [text], as typing would, but with no field focused: the
     * search waits 300 ms in real time, and a blinking cursor would show or
     * not by chance.
     */
    private fun search(text: String) = model<FilesViewModel>().search(text)

    /** The ViewModel [T] of the screen of the test. */
    private inline fun <reified T : ViewModel> model(): T {
        lateinit var model: T
        shown.onActivity { model = ViewModelProvider(it)[T::class.java] }
        return model
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
