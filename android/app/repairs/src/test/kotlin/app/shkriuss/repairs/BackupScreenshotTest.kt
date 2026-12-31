package app.shkriuss.repairs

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
import app.shkriuss.feature.repairs.R
import app.shkriuss.feature.repairs.RepairsServices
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
 * Screenshots of every dialog of a backup and a restore of Repairs, over
 * Settings, in the four standard configurations, as [RepairsScreenshotTest]
 * has the rest of Repairs. `core/backup` draws them, with the name, the
 * counts and the words about photos of Repairs.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedRepairsApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackupScreenshotTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    private lateinit var scenario: ActivityScenario<RepairsActivity>

    /** Holds the storage, so that a progress dialog stays. Opened again at the end of the test. */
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
        if (::scenario.isInitialized) scenario.close()
    }

    /** Starts Repairs, waits until its list shows [ready], and opens Settings. */
    private fun openSettings(ready: String = words(R.string.repairs_no_things)) {
        scenario = ActivityScenario.launch(RepairsActivity::class.java)
        compose.waitForText(ready)
        compose.openSettings()
    }

    /** The same, with two entries and three photos. */
    private fun openSettingsWithEntries() {
        seedTwoEntries()
        openSettings(ready = "Car")
    }

    /** Two entries, and three photos, whose IDs it gives. */
    private fun seedTwoEntries(): List<String> {
        val photos = listOf(newPhoto(), newPhoto(Color.rgb(40, 140, 80)), newPhoto(Color.rgb(60, 90, 200)))
        seed {
            newEntry(newThing("Car"), next = NEXT_YEAR, photos = photos.take(2))
            newEntry(title = "Umbrella", photos = photos.drop(2))
        }
        return photos.map { it.id }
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

    /** Captures every window, the dialog over the screen, once it [shows] these words. */
    private fun captureOnce(shows: String, name: String) {
        compose.waitForText(shows)
        capture(name)
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(name: String) {
        compose.waitUntilDrawn()
        captureScreenRoboImage("src/test/screenshots/${name}_${config.name}.png")
    }

    @Test
    @Config(application = NewRepairsApp::class)
    fun theRecoveryKeyFirstNeededForABackup() {
        openSettings()
        compose.tap(BackupR.string.backup_make_backup)
        captureOnce(words(SecurityR.string.sec_first_need_set_up_title), "FirstNeedBackup")
    }

    // A backup.

    /** With the bar and the percent. As if Repairs were away: the look waits before its first photo. */
    @Test
    fun checkingThePhotos() {
        openSettingsWithEntries()
        testApp.repairs.onScreen(false)
        try {
            compose.makeABackup(scenario)
            compose.waitFor(
                hasContentDescription(words(R.string.repairs_backup_checking_photos)) and SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "0%"),
            )
            capture("BackupCheckingPhotos")
        } finally {
            testApp.repairs.onScreen(true)
        }
        // The backup ends before the test does.
        compose.waitForText(words(BackupR.string.backup_written_title))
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
        openSettingsWithEntries()
        compose.makeABackup(scenario)
        captureOnce(words(BackupR.string.backup_written_title), "BackupWritten")
    }

    /** Two photos are not on this phone, so the dialog says that they are not in the backup. */
    @Test
    fun writtenWithoutTwoPhotos() {
        seedTwoEntries().take(2).forEach { check(streamOf(it).delete()) }
        openSettings(ready = "Car")
        compose.makeABackup(scenario)
        captureOnce(words(BackupR.string.backup_written_title), "BackupPhotosLeftOut")
    }

    /** A photo from before the recovery key whose key is damaged: it cannot move to the recovery key. */
    @Test
    @Config(application = NewRepairsApp::class)
    fun aPhotoCannotMoveYet() {
        damageTheKeyOf(seedTwoEntries().first())
        giveTheAppARecoveryKey()
        openSettings(ready = "Car")
        compose.makeABackup(scenario)
        captureOnce(words(R.string.repairs_backup_photos_moving_text), "BackupPhotosMoving")
    }

    /** The storage refuses the wipe that comes first. */
    @Test
    fun notWiped() {
        seed { deleteEntry(newEntry()) }
        openSettings()
        refuseWritesTo("entry")
        compose.makeABackup(scenario)
        captureOnce(words(R.string.repairs_backup_not_wiped_text), "BackupNotWiped")
    }

    /** Repairs cannot use its keys once the place for the backup is picked. */
    @Test
    fun noKeysForABackup() {
        openSettings()
        compose.makeABackup(scenario) { keyFileCannotBeRead("backup") }
        captureOnce(words(BackupR.string.backup_no_keys_text, "Repairs"), "BackupNoKeys")
    }

    @Test
    fun notWritten() {
        TestDocuments.onOpen = { mode -> if (mode == "wt") throw FileNotFoundException("the storage app refuses") }
        openSettingsWithEntries()
        compose.makeABackup(scenario)
        captureOnce(words(BackupR.string.backup_not_written_text), "BackupNotWritten")
    }

    @Test
    fun writtenAndNotReadAgain() {
        TestDocuments.onOpen = { mode -> if (mode == "r") throw FileNotFoundException("the storage app refuses to read") }
        openSettingsWithEntries()
        compose.makeABackup(scenario)
        captureOnce(words(BackupR.string.backup_not_checked_title), "BackupNotChecked")
    }

    @Test
    fun writtenAndNotUsable() {
        // The storage loses the end of the file between the write and the check.
        TestDocuments.onOpen = { mode -> if (mode == "r") cutTheBackupShort() }
        openSettingsWithEntries()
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
        openSettingsWithEntries()
        val backup = writeABackup()
        holdRead(1)
        compose.pickABackup(scenario, backup)
        captureOnce(words(BackupR.string.backup_checking), "BackupChecking")
    }

    @Test
    fun theQuestion() {
        openSettingsWithEntries()
        compose.pickABackup(scenario, writeABackup())
        captureOnce(words(BackupR.string.backup_restore_question_title), "RestoreQuestion")
    }

    @Test
    fun restoring() {
        openSettingsWithEntries()
        val backup = writeABackup()
        // The first read is the check before the question.
        holdRead(2)
        compose.pickABackup(scenario, backup)
        compose.tap(BackupR.string.backup_restore)
        captureOnce(words(BackupR.string.backup_restoring), "BackupRestoring")
    }

    @Test
    fun restored() {
        openSettingsWithEntries()
        compose.pickABackup(scenario, writeABackup())
        compose.tap(BackupR.string.backup_restore)
        captureOnce(words(BackupR.string.backup_restored_title), "BackupRestored")
    }

    /** A folder stands where the stream of a photo goes, so the photo cannot move in: restoring again brings it. */
    @Test
    fun restoredWithPhotosLeft() {
        val photo = seedTwoEntries().first()
        val backup = writeABackup()
        check(streamOf(photo).delete() && File(streamOf(photo), "in the way").mkdirs())
        openSettings(ready = "Car")
        compose.pickABackup(scenario, backup)
        compose.tap(BackupR.string.backup_restore)
        captureOnce(words(BackupR.string.backup_restored_title), "BackupRestoredPhotosLeft")
    }

    @Test
    fun noRoom() {
        openSettingsWithEntries()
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

    // A file that Repairs does not take.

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
        captureOnce(words(BackupR.string.backup_refused_newer_title, "Repairs"), "RestoreNewerVersion")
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
        compose.pickABackup(scenario, writeABackupOf(OtherContent(dataVersion = 1), keysOfOtherWords(RepairsServices.APP_NAME)))
        captureOnce(words(BackupR.string.backup_refused_other_key_title), "RestoreOtherKey")
    }

    /** Repairs cannot use its keys once the backup is picked. */
    @Test
    fun noKeysForARestore() {
        openSettings()
        val backup = writeABackupOf(OtherContent(dataVersion = 1))
        compose.pickABackup(scenario, backup) { keyFileCannotBeRead("backup") }
        captureOnce(words(BackupR.string.backup_refused_no_keys_title), "RestoreNoKeys")
    }

    @Test
    fun damaged() {
        openSettingsWithEntries()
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
        captureOnce(words(BackupR.string.backup_unreadable_title, "Repairs"), "RestoreUnreadable")
    }

    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = ScreenshotConfig.all()
    }
}
