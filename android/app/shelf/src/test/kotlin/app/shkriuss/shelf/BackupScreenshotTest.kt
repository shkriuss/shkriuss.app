package app.shkriuss.shelf

import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import app.shkriuss.core.backup.R as BackupR
import app.shkriuss.core.crypto.AppName
import app.shkriuss.core.security.R as SecurityR
import app.shkriuss.core.testing.OtherContent
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.giveTheAppARecoveryKey
import app.shkriuss.core.testing.keysOfOtherWords
import app.shkriuss.core.testing.otherRecord
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.waitUntilDrawn
import app.shkriuss.core.testing.words
import app.shkriuss.feature.shelf.R
import app.shkriuss.feature.shelf.ShelfServices
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Screenshots of every dialog of a backup and a restore of Shelf, over
 * Settings, in the four standard configurations, as [ShelfScreenshotTest]
 * has the rest of Shelf. `core/backup` draws them, with the name and the
 * counts of Shelf.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedShelfApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackupScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    private lateinit var scenario: ActivityScenario<ShelfActivity>

    /** Holds the storage, so that a progress dialog stays. Opened again at the end of the test. */
    private val held = CountDownLatch(1)

    @Before
    fun aFilePicker() = pickerDocuments()

    @After
    fun closeTheScreen() {
        held.countDown()
        TestDocuments.onOpen = {}
        if (::scenario.isInitialized) scenario.close()
    }

    /** Starts Shelf with two items and three photos, or with nothing, and opens Settings. */
    private fun openSettings(withItems: Boolean = false) {
        if (withItems) {
            val photos = listOf(newPhoto(), newPhoto(Color.rgb(40, 140, 80)), newPhoto(Color.rgb(60, 90, 200)))
            seed {
                newChair(photos = photos.take(2))
                newItem("Drill", photos = photos.drop(2))
            }
        }
        start(ready = if (withItems) "Folding chair" else words(R.string.shelf_no_items_yet))
    }

    private fun start(ready: String) {
        use24HourClock()
        scenario = ActivityScenario.launch(ShelfActivity::class.java)
        compose.waitForText(ready)
        compose.openSettings()
    }

    /** The storage does not answer the read with that number, counted from 1. At the end of the test it fails, and nothing changes. */
    private fun holdRead(number: Int) {
        val reads = AtomicInteger()
        TestDocuments.onOpen = { mode ->
            if (mode == "r" && reads.incrementAndGet() == number) {
                held.await()
                throw FileNotFoundException("the test has ended")
            }
        }
    }

    private fun captureOnce(shows: String, name: String) {
        compose.waitForText(shows)
        compose.waitUntilDrawn()
        capture(name)
    }

    /** Captures every window: the dialog over the screen. */
    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String) = captureScreenRoboImage("src/test/screenshots/${name}_${config.name}.png")

    @Test
    @Config(application = NewShelfApp::class)
    fun theRecoveryKeyFirstNeededForABackup() {
        openSettings()
        compose.tap(BackupR.string.backup_make_backup)
        captureOnce(words(SecurityR.string.sec_first_need_set_up_title), "FirstNeedBackup")
    }

    // A backup.

    /** With the bar and the percent, before the backup is written. As if Shelf were away: the look waits before its first photo. */
    @Test
    fun checkingThePhotos() {
        openSettings(withItems = true)
        val services = testApp.test.services
        services.onScreen(false)
        try {
            compose.makeABackup(scenario)
            compose.waitFor(
                hasContentDescription(words(R.string.shelf_backup_checking_photos)) and
                    SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "0%"),
            )
            compose.waitUntilDrawn()
            capture("BackupCheckingPhotos")
        } finally {
            services.onScreen(true)
        }
    }

    /** A photo made before the recovery key, whose key is damaged: it cannot move to the recovery key, and no backup is made. */
    @Test
    @Config(application = NewShelfApp::class)
    fun photosThatCannotMoveYet() {
        val photo = newPhoto()
        seed { newChair(photos = listOf(photo)) }
        damageTheKeyOf(photo.id)
        giveTheAppARecoveryKey()
        start(ready = "Folding chair")
        compose.makeABackup(scenario)
        captureOnce(words(R.string.shelf_backup_photos_moving_text), "BackupPhotosMoving")
    }

    /** With two photos that are not on this phone, so the dialog says that they are not in the backup: its longest words. */
    @Test
    fun writtenWithoutTwoPhotos() {
        val gone = List(2) { newPhoto() }
        seed { newItem("Tent", photos = gone) }
        gone.forEach { removeTheStreamOf(it.id) }
        openSettings(withItems = true)
        compose.makeABackup(scenario)
        captureOnce(words(BackupR.string.backup_written_title), "BackupPhotosLeftOut")
    }

    @Test
    fun writing() {
        TestDocuments.onOpen = { held.await() }
        openSettings()
        compose.makeABackup(scenario)
        captureOnce(words(BackupR.string.backup_writing), "BackupWriting")
    }

    @Test
    fun written() {
        openSettings(withItems = true)
        compose.makeABackup(scenario)
        captureOnce(words(BackupR.string.backup_written_title), "BackupWritten")
    }

    /** The storage refuses the wipe that comes first. */
    @Test
    fun notWiped() {
        seed { deleteItem(newItem("Tent")) }
        openSettings()
        refuseWritesTo("item")
        compose.makeABackup(scenario)
        captureOnce(words(R.string.shelf_backup_not_wiped_text), "BackupNotWiped")
    }

    @Test
    fun notWritten() {
        TestDocuments.onOpen = { mode -> if (mode == "wt") throw FileNotFoundException("the storage app refuses") }
        openSettings(withItems = true)
        compose.makeABackup(scenario)
        captureOnce(words(BackupR.string.backup_not_written_text), "BackupNotWritten")
    }

    @Test
    fun writtenAndNotReadAgain() {
        TestDocuments.onOpen = { mode -> if (mode == "r") throw FileNotFoundException("the storage app refuses to read") }
        openSettings(withItems = true)
        compose.makeABackup(scenario)
        captureOnce(words(BackupR.string.backup_not_checked_title), "BackupNotChecked")
    }

    @Test
    fun writtenAndNotUsable() {
        // The storage loses the end of the file between the write and the check.
        TestDocuments.onOpen = { mode -> if (mode == "r") cutTheBackupShort() }
        openSettings(withItems = true)
        compose.makeABackup(scenario)
        captureOnce(words(BackupR.string.backup_not_usable_title), "BackupNotUsable")
    }

    private fun cutTheBackupShort() {
        val file = TestDocuments.file(BACKUP_NAME)
        file.writeBytes(file.readBytes().dropLast(10).toByteArray())
    }

    // A restore.

    @Test
    fun checking() {
        openSettings(withItems = true)
        val backup = writeABackup()
        holdRead(1)
        compose.pickABackup(scenario, backup)
        captureOnce(words(BackupR.string.backup_checking), "BackupChecking")
    }

    @Test
    fun theQuestion() {
        openSettings(withItems = true)
        compose.pickABackup(scenario, writeABackup())
        captureOnce(words(BackupR.string.backup_restore_question_title), "RestoreQuestion")
    }

    @Test
    fun restoring() {
        openSettings(withItems = true)
        val backup = writeABackup()
        // The first read is the check before the question.
        holdRead(2)
        compose.pickABackup(scenario, backup)
        compose.tap(BackupR.string.backup_restore)
        captureOnce(words(BackupR.string.backup_restoring), "BackupRestoring")
    }

    @Test
    fun restored() {
        openSettings(withItems = true)
        compose.pickABackup(scenario, writeABackup())
        compose.tap(BackupR.string.backup_restore)
        captureOnce(words(BackupR.string.backup_restored_title), "BackupRestored")
    }

    /** A folder stands where the stream of a photo goes, so the photo cannot move in: restoring again brings it. */
    @Test
    fun restoredWithoutAPhoto() {
        val photo = newPhoto()
        val backup = writeABackupOfAnotherPhone { newChair(photos = listOf(photo)) }
        File(testApp.test.services.repository.files.store.stream(photo.id), "in the way").mkdirs()
        openSettings()
        compose.pickABackup(scenario, backup)
        compose.tap(BackupR.string.backup_restore)
        captureOnce(words(BackupR.string.backup_restored_title), "BackupRestoredPhotosLeft")
    }

    @Test
    fun noRoom() {
        openSettings(withItems = true)
        compose.pickABackup(scenario, writeABackup())
        compose.waitForText(words(BackupR.string.backup_restore_question_title))
        // The folder for the restore cannot be made: a file stands in its place.
        File(RuntimeEnvironment.getApplication().noBackupFilesDir, "shk-restore").apply {
            deleteRecursively()
            writeText("in the way")
        }
        compose.tap(BackupR.string.backup_restore)
        captureOnce(words(BackupR.string.backup_no_room_title), "RestoreNoRoom")
    }

    // A file that Shelf does not take.

    @Test
    fun notABackup() {
        TestDocuments.file("photo.jpg").writeText("not a backup")
        openSettings()
        compose.pickABackup(scenario, TestDocuments.uri("photo.jpg"))
        captureOnce(words(BackupR.string.backup_refused_not_a_backup_title), "RestoreNotABackup")
    }

    @Test
    fun ofANewerVersion() {
        openSettings()
        compose.pickABackup(scenario, writeABackupOf(OtherContent(dataVersion = 2)))
        captureOnce(words(BackupR.string.backup_refused_newer_title, "Shelf"), "RestoreNewerVersion")
    }

    @Test
    fun ofAnotherApp() {
        val water = AppName.of("water")
        openSettings()
        compose.pickABackup(scenario, writeABackupOf(OtherContent(dataVersion = 1), keysOfOtherWords(water), water))
        captureOnce(words(BackupR.string.backup_refused_other_app_title), "RestoreOtherApp")
    }

    /** The longest words of a restore. The short name of the key comes from fixed words, so it is the same in every run. */
    @Test
    fun ofOtherWords() {
        openSettings()
        compose.pickABackup(scenario, writeABackupOf(OtherContent(dataVersion = 1), keysOfOtherWords(ShelfServices.APP_NAME)))
        captureOnce(words(BackupR.string.backup_refused_other_key_title), "RestoreOtherKey")
    }

    @Test
    fun damaged() {
        openSettings(withItems = true)
        val backup = writeABackup()
        cutTheBackupShort()
        compose.pickABackup(scenario, backup)
        captureOnce(words(BackupR.string.backup_refused_damaged_title), "RestoreDamaged")
    }

    @Test
    fun notRead() {
        TestDocuments.onOpen = { throw FileNotFoundException("the storage app refuses") }
        openSettings()
        compose.pickABackup(scenario, TestDocuments.uri(BACKUP_NAME))
        captureOnce(words(BackupR.string.backup_not_read_title), "RestoreNotRead")
    }

    @Test
    fun unreadable() {
        openSettings()
        compose.pickABackup(scenario, writeABackupOf(OtherContent(dataVersion = 1, listOf(otherRecord("note")))))
        captureOnce(words(BackupR.string.backup_unreadable_title, "Shelf"), "RestoreUnreadable")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
